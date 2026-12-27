package com.undeadliner.secret.vault

private val WORDS = Regex("\\s+")

private fun textOf(entry: VaultEntry): String =
    listOf(entry.name, entry.description, entry.group, entry.login.orEmpty()).joinToString("\n").lowercase()

/** Every word has to be somewhere in the name, description, group or login; never in the value. */
fun search(entries: List<OpenedEntry>, query: String, group: String?): List<OpenedEntry> {
    val words = query.lowercase().split(WORDS).filter(String::isNotEmpty)
    return entries.filter { (_, _, entry) ->
        (group == null || entry.group == group) && textOf(entry).let { text -> words.all(text::contains) }
    }
}

fun groupsOf(entries: List<OpenedEntry>): List<String> =
    entries.map { it.entry.group }.distinct().sortedWith(compareBy(String::isEmpty, String::lowercase))

/** By group and name; the entries without a group come last. */
fun grouped(entries: List<OpenedEntry>): Map<String, List<OpenedEntry>> {
    val byGroup = entries.groupBy { it.entry.group }
    return groupsOf(entries).associateWith { group -> byGroup.getValue(group).sortedBy { it.entry.name.lowercase() } }
}
