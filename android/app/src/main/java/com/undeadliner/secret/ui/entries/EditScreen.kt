package com.undeadliner.secret.ui.entries

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.undeadliner.secret.R
import com.undeadliner.secret.app.EntryForm
import com.undeadliner.secret.app.FormProblem
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.app.formOf
import com.undeadliner.secret.app.problems
import com.undeadliner.secret.app.toEntry
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.ui.ConfirmDialog
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.groupsOf
import com.undeadliner.secret.vault.planSave
import kotlinx.coroutines.launch

private const val ENTRY_ID_BYTES = 12

/** [onDone] gets the id of the entry to show, or `null` to go back to the list. */
@Composable
fun EditScreen(opened: OpenedEntry?, entries: List<OpenedEntry>, onChange: Change, onDone: (String?) -> Unit) {
    /* Kept from the moment the form opened: another device may change the entry meanwhile. */
    val original = remember { opened }
    val entryId = remember { original?.entryId ?: toBase64url(randomBytes(ENTRY_ID_BYTES)) }
    val before = remember { original?.entry?.let(::formOf) ?: EntryForm() }
    val groups = remember(entries) { groupsOf(entries).filter(String::isNotEmpty) }
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf(before) }
    var problems by remember { mutableStateOf(emptySet<FormProblem>()) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var isLeaving by remember { mutableStateOf(false) }

    fun leave() {
        if (form == before) onDone(original?.entryId) else isLeaving = true
    }

    fun save() {
        problems = form.problems()
        if (problems.isNotEmpty() || isSaving) {
            return
        }
        isSaving = true
        scope.launch {
            notice = onChange(planSave(entryId, original?.entry, form.toEntry(original?.entry)))
            isSaving = false
            if (notice == null) {
                onDone(entryId)
            }
        }
    }

    BackHandler(onBack = ::leave)
    Page(
        title = stringResource(if (original == null) R.string.new_entry else R.string.edit),
        onBack = ::leave,
        actions = {
            TextButton(onClick = ::save, enabled = !isSaving) { Text(stringResource(if (isSaving) R.string.saving else R.string.save)) }
        },
    ) { inner ->
        ScrollingColumn(inner) {
            NoticeBanner(notice)
            EntryFields(form, groups, problems, original?.entry?.value) { changed ->
                form = changed
                problems = emptySet()
            }
        }
    }
    if (isLeaving) {
        ConfirmDialog(
            title = stringResource(R.string.discard_title),
            text = stringResource(R.string.discard_text),
            yes = R.string.discard,
            no = R.string.stay,
            onYes = { onDone(original?.entryId) },
            onNo = { isLeaving = false },
        )
    }
}
