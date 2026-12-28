package com.undeadliner.secret.ui.entries

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.approval.shownLines
import com.undeadliner.secret.ui.ConfirmDialog
import com.undeadliner.secret.ui.IconAction
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.Plan
import com.undeadliner.secret.vault.VaultEntry
import com.undeadliner.secret.vault.planRemove
import kotlinx.coroutines.launch

typealias Change = suspend ((List<OpenedEntry>) -> Plan) -> Notice?

@Composable
fun EntryScreen(opened: OpenedEntry?, canEdit: Boolean, onCopy: (String) -> Unit, onEdit: () -> Unit, onChange: Change, onBack: () -> Unit) {
    if (opened == null) {
        /* Another device has deleted it meanwhile, or this one just did. */
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val scope = rememberCoroutineScope()
    var isDeleting by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    Page(
        title = shown(opened.entry.name),
        onBack = onBack,
        actions = {
            if (canEdit) {
                IconAction(R.drawable.ic_edit, stringResource(R.string.edit), enabled = !isBusy, onClick = onEdit)
                IconAction(R.drawable.ic_delete, stringResource(R.string.delete), enabled = !isBusy) { isDeleting = true }
            }
        },
    ) { inner ->
        ScrollingColumn(inner) {
            NoticeBanner(notice)
            ValueCard(opened.entry, onCopy)
            Details(opened.entry, onCopy)
        }
    }
    if (isDeleting) {
        ConfirmDialog(
            title = stringResource(R.string.delete_title, shown(opened.entry.name)),
            text = stringResource(R.string.delete_text),
            yes = R.string.delete,
            no = R.string.cancel,
            onYes = {
                isDeleting = false
                isBusy = true
                scope.launch {
                    notice = onChange(planRemove(opened.entryId))
                    isBusy = false
                }
            },
            onNo = { isDeleting = false },
        )
    }
}

@Composable
private fun Details(entry: VaultEntry, onCopy: (String) -> Unit) {
    Detail(R.string.field_login, entry.login, onCopy)
    Detail(R.string.field_address, entry.address, onCopy)
    Detail(R.string.field_description, entry.description)
    Detail(R.string.field_group, groupName(entry.group))
    Detail(R.string.field_kind, stringResource(wordOf(entry.kind)))
    Detail(R.string.field_expires, entry.expires)
}

@Composable
private fun Detail(@StringRes label: Int, text: String?, onCopy: ((String) -> Unit)? = null) {
    if (text.isNullOrEmpty()) {
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(shownLines(text), style = MaterialTheme.typography.bodyLarge)
        }
        onCopy?.let { IconAction(R.drawable.ic_copy, stringResource(R.string.copy_field, stringResource(label))) { it(text) } }
    }
}
