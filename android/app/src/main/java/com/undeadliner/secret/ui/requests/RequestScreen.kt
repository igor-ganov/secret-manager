package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
    val refuse = { decision.make({ refuse(waiting) }, onBack) }
    when (waiting) {
        is Waiting.NewComputer -> LaunchedEffect(Unit) { onBack() }
        is Waiting.Unreadable -> RequestPage(waiting, decision, null, false, {}, refuse, onBack) { Text(stringResource(R.string.request_unreadable_text)) }
        is Waiting.Question -> when (val action = waiting.ask.action) {
            is Action.Read -> ReadRequest(waiting, action.names, entries, decision, refuse, onBack)
            Action.ListNames -> ListRequest(waiting, entries, decision, refuse, onBack)
            is Action.Save -> SaveRequest(waiting, action.entry, entries, decision, refuse, onBack)
            is Action.SaveUnknown -> RequestPage(waiting, decision, null, false, {}, refuse, onBack) {
                Section(shown(action.name))
                Text(stringResource(R.string.request_unknown, action.fields.joinToString { shown(it) }))
            }
        }
    }
}

@Composable
internal fun RequestPage(
    waiting: Waiting,
    decision: Decision,
    allow: String?,
    canAllow: Boolean,
    onAllow: () -> Unit,
    onRefuse: () -> Unit,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Page(
        title = stringResource(R.string.requests_one),
        onBack = onBack,
        bottom = { AnswerBar(decision, allow, canAllow, onAllow, onRefuse) },
    ) { inner ->
        ScrollingColumn(inner) {
            NoticeBanner(decision.notice)
            Fact(R.string.field_computer, shown(waiting.label))
            (waiting as? Waiting.Question)?.ask?.let { ask ->
                Fact(R.string.field_reason, shown(ask.reason))
                Fact(R.string.field_program, shown(ask.program))
            }
            Fact(R.string.field_time, timeOf(waiting.since))
            content()
        }
    }
}

@Composable
private fun ListRequest(question: Waiting.Question, entries: List<OpenedEntry>, decision: Decision, onRefuse: () -> Unit, onBack: () -> Unit) {
    RequestPage(question, decision, stringResource(R.string.allow), true, { decision.make({ giveNames(question, entries) }, onBack) }, onRefuse, onBack) {
        Section(R.string.wants_list)
        Text(pluralStringResource(R.plurals.wants_entries, entries.size, entries.size), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.request_list_text))
    }
}

@Composable
private fun ReadRequest(
    question: Waiting.Question,
    names: List<String>,
    entries: List<OpenedEntry>,
    decision: Decision,
    onRefuse: () -> Unit,
    onBack: () -> Unit,
) {
    /* What the owner has decided; the rest follows the entries, which may still be loading. */
    val decided = remember { mutableStateMapOf<Int, Choice>() }
    var choosing by remember { mutableStateOf<Int?>(null) }
    val choices = firstChoices(names, entries).mapIndexed { at, first -> decided[at] ?: first }
    val items = itemsOf(names, choices, entries)
    val given = items.count { it is ReadItem.Given }
    choosing?.let { at ->
        PickEntry(names[at], entries, onPick = { decided[at] = Choice.Give(it); choosing = null }, onBack = { choosing = null })
        return
    }
    val allow = if (given == names.size) stringResource(R.string.allow) else stringResource(R.string.allow_some, given, names.size)
    RequestPage(question, decision, allow, given > 0, { decision.make({ giveEntries(question, items) }, onBack) }, onRefuse, onBack) {
        Section(R.string.request_read_title)
        names.forEachIndexed { at, asked ->
            AskedEntry(
                asked = asked,
                entry = (items[at] as? ReadItem.Given)?.entry,
                isMatched = exactMatch(asked, entries) != null,
                isEnabled = !decision.isBusy,
                onGive = { isGiven -> if (isGiven) decided.remove(at) else decided[at] = Choice.Refuse },
                onChoose = { choosing = at },
            )
        }
    }
}

@Composable
private fun AskedEntry(asked: String, entry: VaultEntry?, isMatched: Boolean, isEnabled: Boolean, onGive: (Boolean) -> Unit, onChoose: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            if (isMatched || entry != null) {
                GiveSwitch(asked, entry, isEnabled, onGive)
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

/** The whole row switches; TalkBack reads the name and what is given for it. */
@Composable
private fun GiveSwitch(asked: String, entry: VaultEntry?, isEnabled: Boolean, onGive: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(entry != null, enabled = isEnabled, role = Role.Checkbox, onValueChange = onGive).heightIn(min = 56.dp).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = entry != null, onCheckedChange = null, enabled = isEnabled)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(shown(asked), style = MaterialTheme.typography.titleMedium)
            entry?.takeIf { it.name != asked }?.let { Text(stringResource(R.string.request_instead, shown(it.name)), style = MaterialTheme.typography.bodyMedium) }
            entry?.let { given ->
                listOf(given.login.orEmpty(), given.description, groupName(given.group)).filter(String::isNotEmpty).take(2).joinToString(" · ") { shown(it) }.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SaveRequest(
    question: Waiting.Question,
    asked: VaultEntry,
    entries: List<OpenedEntry>,
    decision: Decision,
    onRefuse: () -> Unit,
    onBack: () -> Unit,
) {
    val current = exactMatch(asked.name, entries)
    val newId = remember { toBase64url(randomBytes(ENTRY_ID_BYTES)) }
    val wanted = proposed(asked, current?.entry)
    val changes = changesOf(current?.entry, wanted)
    val save = { decision.make({ save(question, current?.entryId ?: newId, current?.entry, wanted) }, onBack) }
    RequestPage(question, decision, stringResource(R.string.allow_save), true, save, onRefuse, onBack) {
        Section(shown(asked.name))
        Text(stringResource(if (current == null) R.string.request_new_entry else if (changes.isEmpty()) R.string.request_same else R.string.request_replaces))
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
