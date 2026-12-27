package com.undeadliner.secret.vault

/** The owner's changes on top of what is there now: an untouched field keeps the other device's value. */
private fun merged(original: VaultEntry, draft: VaultEntry, current: VaultEntry): VaultEntry {
    fun <T> pick(field: (VaultEntry) -> T): T = if (field(draft) == field(original)) field(current) else field(draft)
    return VaultEntry(
        name = pick(VaultEntry::name),
        kind = pick(VaultEntry::kind),
        value = pick(VaultEntry::value),
        description = pick(VaultEntry::description),
        group = pick(VaultEntry::group),
        login = pick(VaultEntry::login),
        address = pick(VaultEntry::address),
        expires = pick(VaultEntry::expires),
        extra = pick(VaultEntry::extra),
    )
}

/** [original] is the entry the form was opened with, `null` for a new one. */
fun planSave(entryId: String, original: VaultEntry?, draft: VaultEntry): (List<OpenedEntry>) -> Plan = { entries ->
    val current = entries.find { it.entryId == entryId }?.entry
    val wanted = if (original != null && current != null) merged(original, draft, current) else draft
    when {
        original != null && current == null -> Plan.Stop(StopReason.Gone)
        entries.any { it.entryId != entryId && it.entry.name == wanted.name } -> Plan.Stop(StopReason.NameTaken)
        else -> Plan.Change(listOf(EntryEdit.Put(entryId, wanted)))
    }
}

fun planRemove(entryId: String): (List<OpenedEntry>) -> Plan = { entries ->
    if (entries.any { it.entryId == entryId }) Plan.Change(listOf(EntryEdit.Remove(entryId))) else Plan.Stop(StopReason.Gone)
}
