package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.Choice
import com.undeadliner.secret.approval.Field
import com.undeadliner.secret.approval.FieldChange
import com.undeadliner.secret.approval.ReadItem
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.changesOf
import com.undeadliner.secret.approval.exactMatch
import com.undeadliner.secret.approval.firstChoices
import com.undeadliner.secret.approval.itemsOf
import com.undeadliner.secret.approval.proposed
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.approval.similarTo
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn
import com.undeadliner.secret.ui.Section
import com.undeadliner.secret.ui.entries.groupName
import com.undeadliner.secret.ui.entries.wordOf
import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.VaultEntry

private const val ENTRY_ID_BYTES = 12

/** One request. It stays the one that was opened: what the server shows later cannot take its place under the finger. */
@Composable
fun RequestScreen(waiting: Waiting, entries: List<OpenedEntry>, onAnswer: suspend (Work) -> Notice?, onBack: () -> Unit) {
    val decision = rememberDecision(onAnswer)
    val asking = Asking(waiting, decision, { decision.make({ refuse(waiting) }, onBack) }, onBack)
    when (waiting) {
        is Waiting.NewComputer -> LaunchedEffect(Unit) { onBack() }
        is Waiting.Unreadable -> RequestPage(asking, null) { Text(stringResource(R.string.request_unreadable_text)) }
        is Waiting.Question -> when (val action = waiting.ask.action) {
            is Action.Read -> ReadRequest(asking, waiting, action.names, entries)
            Action.ListNames -> ListRequest(asking, waiting, entries)
            is Action.Save -> SaveRequest(asking, waiting, action.entry, entries)
            is Action.SaveUnfit -> RequestPage(asking, null) {
                Section(shown(action.name))
                Text(if (action.fields.isEmpty()) stringResource(R.string.request_unfit) else stringResource(R.string.request_unknown, action.fields.joinToString { shown(it) }))
            }
        }
    }
}

/** What stays the same on the page of every request. [yes] is `null` when there is only "no". */
internal class Asking(val waiting: Waiting, val decision: Decision, val onRefuse: () -> Unit, val onBack: () -> Unit)

/** [about] says once more, next to the button, what will happen: the page may be longer than the screen. */
internal class Yes(val label: String, val about: String, val isReady: Boolean = true, val onPress: () -> Unit)

@Composable
internal fun RequestPage(asking: Asking, yes: Yes?, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    val waiting = asking.waiting
    Page(
        title = stringResource(R.string.requests_one),
        onBack = asking.onBack,
        bottom = { AnswerBar(asking.decision, yes, asking.onRefuse) },
    ) { inner ->
        ScrollingColumn(inner, scroll) {
            Fact(R.string.field_computer, shown(waiting.label))
            (waiting as? Waiting.Question)?.let { question ->
                if (!question.isConfirmedHere) {
                    Text(stringResource(R.string.computer_not_here), color = MaterialTheme.colorScheme.error)
                }
                Fact(R.string.field_reason, shown(question.ask.reason))
                Fact(R.string.field_program, shown(question.ask.program))
            }
            Fact(R.string.field_time, timeOf(waiting.since))
            content()
        }
    }
}

@Composable
private fun ListRequest(asking: Asking, question: Waiting.Question, entries: List<OpenedEntry>) {
    val yes = Yes(stringResource(R.string.allow), stringResource(R.string.wants_list)) { asking.decision.make({ giveNames(question) }, asking.onBack) }
    RequestPage(asking, yes) {
        Section(R.string.wants_list)
        Text(pluralStringResource(R.plurals.wants_entries, entries.size, entries.size), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.request_list_text))
    }
}

@Composable
private fun ReadRequest(asking: Asking, question: Waiting.Question, names: List<String>, entries: List<OpenedEntry>) {
    /* What the owner has decided; the rest follows the entries, which may still be loading. */
    val picked = remember { mutableStateMapOf<Int, String>() }
    val declined = remember { mutableStateMapOf<Int, Boolean>() }
    var choosing by remember { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()
    val candidates = firstChoices(names, entries).mapIndexed { at, first -> picked[at]?.let(Choice::Give) ?: first }
    val choices = candidates.mapIndexed { at, candidate -> if (at in declined) Choice.Refuse else candidate }
    choosing?.let { at ->
        val pick = { entryId: String -> picked[at] = entryId; declined.remove(at); choosing = null }
        PickEntry(names[at], entries, onPick = pick, onBack = { choosing = null })
        return
    }
    val given = itemsOf(names, choices, entries).filterIsInstance<ReadItem.Given>().map { shown(it.entry.name) }
    val label = if (given.size == names.size) stringResource(R.string.allow) else stringResource(R.string.allow_some, given.size, names.size)
    val about = if (given.isEmpty()) stringResource(R.string.request_nothing_chosen) else stringResource(R.string.request_will_give, given.joinToString())
    val yes = Yes(label, about, given.isNotEmpty()) { asking.decision.make({ giveEntries(question, names, choices, entries) }, asking.onBack) }
    RequestPage(asking, yes, scroll) {
        Section(R.string.request_read_title)
        itemsOf(names, candidates, entries).forEachIndexed { at, item ->
            AskedEntry(
                asked = item.asked,
                entry = (item as? ReadItem.Given)?.entry,
                isGiven = at !in declined,
                isMatched = exactMatch(item.asked, entries) != null,
                isEnabled = !asking.decision.isBusy,
                onGive = { isGiven -> if (isGiven) declined.remove(at) else declined[at] = true },
                onChoose = { choosing = at },
            )
        }
    }
}

@Composable
private fun AskedEntry(
    asked: String,
    entry: VaultEntry?,
    isGiven: Boolean,
    isMatched: Boolean,
    isEnabled: Boolean,
    onGive: (Boolean) -> Unit,
    onChoose: () -> Unit,
) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            if (entry != null) {
                GiveSwitch(asked, entry, isGiven, isEnabled, onGive)
            } else {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) { Text(shown(asked), style = MaterialTheme.typography.titleMedium) }
            }
            if (!isMatched) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Glyph(R.drawable.ic_warning, Modifier.size(20.dp))
                    Text(stringResource(R.string.request_no_match), style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = onChoose, enabled = isEnabled, modifier = Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp)) {
                    Text(stringResource(if (entry == null) R.string.request_choose else R.string.request_choose_other))
                }
            }
        }
    }
}

/** The whole row switches; TalkBack reads the entry that is given and, when it has another name, what was asked. */
@Composable
private fun GiveSwitch(asked: String, entry: VaultEntry, isGiven: Boolean, isEnabled: Boolean, onGive: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(isGiven, enabled = isEnabled, role = Role.Checkbox, onValueChange = onGive).heightIn(min = 56.dp).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = isGiven, onCheckedChange = null, enabled = isEnabled)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(shown(entry.name), style = MaterialTheme.typography.titleMedium)
            if (entry.name != asked) {
                Text(stringResource(R.string.request_asked_for, shown(asked)), style = MaterialTheme.typography.bodyMedium)
            }
            listOf(entry.login.orEmpty(), entry.description, groupName(entry.group)).filter(String::isNotEmpty).take(2).joinToString(" · ") { shown(it) }.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SaveRequest(asking: Asking, question: Waiting.Question, asked: VaultEntry, entries: List<OpenedEntry>) {
    val current = exactMatch(asked.name, entries)
    val newId = remember { toBase64url(randomBytes(ENTRY_ID_BYTES)) }
    val wanted = proposed(asked, current?.entry)
    val changes = changesOf(current?.entry, wanted)
    val isReplacing = current != null && changes.any { it.field == Field.Value }
    val name = shown(asked.name)
    val yes = Yes(
        label = stringResource(if (isReplacing) R.string.allow_replace else R.string.allow_save),
        about = stringResource(if (isReplacing) R.string.request_will_replace else R.string.wants_save, name),
    ) { asking.decision.make({ save(question, current?.entryId ?: newId, current?.entry, wanted) }, asking.onBack) }
    RequestPage(asking, yes) {
        Section(name)
        if (isReplacing) {
            Text(stringResource(R.string.request_will_replace, name), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
        }
        Text(stringResource(if (current == null) R.string.request_new_entry else if (changes.isEmpty()) R.string.request_same else R.string.request_replaces))
        similarTo(asked.name, entries).takeIf { current == null && it.isNotEmpty() }?.let { similar ->
            Text(stringResource(R.string.request_similar, similar.joinToString { shown(it) }), color = MaterialTheme.colorScheme.error)
        }
        changes.forEach { ChangedField(it, wanted.kind, isNew = current == null) }
    }
}

@Composable
private fun ChangedField(change: FieldChange, kind: EntryKind, isNew: Boolean) {
    val after = when (change.field) {
        Field.Value -> stringResource(if (isNew) R.string.request_value_new else R.string.request_value_replaced)
        Field.Kind -> stringResource(wordOf(kind))
        else -> shown(change.after.orEmpty())
    }
    val before = when (change.field) {
        Field.Kind -> EntryKind.entries.find { it.word == change.before }?.let { stringResource(wordOf(it)) }
        else -> change.before?.let(::shown)
    }
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Fact(labelOf(change.field), after)
        before?.let { Text(stringResource(R.string.request_before, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
