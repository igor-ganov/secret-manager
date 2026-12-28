package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.EntryEdit
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.Plan
import com.undeadliner.secret.vault.StopReason
import com.undeadliner.secret.vault.VaultEntry
import com.undeadliner.secret.vault.planSave

/** What the owner decided about one asked name. */
sealed interface Choice {
    data class Give(val entryId: String) : Choice
    data object Refuse : Choice

    /** No entry has exactly this name: the owner has to say which one is meant, or gives none. */
    data object Open : Choice
}

/** Only one entry with exactly this name counts as a match; anything else is the owner's to decide (AP-3.5). */
fun exactMatch(asked: String, entries: List<OpenedEntry>): OpenedEntry? = entries.singleOrNull { it.entry.name == asked }

fun firstChoices(names: List<String>, entries: List<OpenedEntry>): List<Choice> =
    names.map { name -> exactMatch(name, entries)?.let { Choice.Give(it.entryId) } ?: Choice.Open }

/** An entry that is gone meanwhile is not given. */
fun itemsOf(names: List<String>, choices: List<Choice>, entries: List<OpenedEntry>): List<ReadItem> =
    names.zip(choices) { asked, choice ->
        (choice as? Choice.Give)
            ?.let { given -> entries.find { it.entryId == given.entryId } }
            ?.let { ReadItem.Given(asked, it.entry) }
            ?: ReadItem.Refused(asked)
    }

/**
 * What the entry will be. The computer cannot see the entry it changes, so a field it left empty says nothing about it and
 * keeps what is there. So does the kind, which the computer can only have guessed, and the fields a newer client has added.
 */
fun proposed(asked: VaultEntry, current: VaultEntry?): VaultEntry = if (current == null) asked else asked.copy(
    kind = current.kind,
    description = asked.description.ifEmpty { current.description },
    group = asked.group.ifEmpty { current.group },
    login = asked.login ?: current.login,
    address = asked.address ?: current.address,
    expires = asked.expires ?: current.expires,
    extra = current.extra,
)

private fun looksOf(name: String): String = shown(name).filterNot(Char::isWhitespace).lowercase()

/** Names that a person would take for this one, for a new entry that may be meant for an old one. */
fun similarTo(name: String, entries: List<OpenedEntry>): List<String> =
    entries.map { it.entry.name }.filter { looksOf(it) == looksOf(name) }

/** [shown] is the entry the owner saw next to the new one, `null` for a new entry. Saving twice changes nothing more. */
fun planAskedSave(entryId: String, shown: VaultEntry?, wanted: VaultEntry): (List<OpenedEntry>) -> Plan = { entries ->
    val current = entries.find { it.entryId == entryId }?.entry
    when {
        entries.any { it.entry == wanted } -> Plan.Change(emptyList<EntryEdit>())
        current != null && current != shown -> Plan.Stop(StopReason.Changed)
        else -> planSave(entryId, shown, wanted)(entries)
    }
}
