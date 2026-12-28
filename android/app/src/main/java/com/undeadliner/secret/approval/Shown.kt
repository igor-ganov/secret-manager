package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.VaultEntry

private const val MAX_SHOWN = 500

/* Line ends could draw a second field, and marks of direction or without a width could make one name look like another. */
private val INVISIBLE = Regex("""[\p{Cntrl}\p{Cf}\p{Zl}\p{Zp}]+""")

/** A text that a program on a computer wrote, for the owner to read before a decision. */
fun shown(text: String): String = text.replace(INVISIBLE, " ").trim().let { if (it.length > MAX_SHOWN) it.take(MAX_SHOWN) + "…" else it }

enum class Field { Name, Kind, Value, Description, Group, Login, Address, Expires }

/** One field that a save changes. The value itself is never here: [before] and [after] are `null` for it. */
data class FieldChange(val field: Field, val before: String?, val after: String?)

private fun textsOf(entry: VaultEntry): List<Pair<Field, String>> = listOf(
    Field.Description to entry.description,
    Field.Group to entry.group,
    Field.Login to entry.login.orEmpty(),
    Field.Address to entry.address.orEmpty(),
    Field.Expires to entry.expires.orEmpty(),
)

/** What becomes different; for a new entry that is every field that is filled in. */
fun changesOf(current: VaultEntry?, wanted: VaultEntry): List<FieldChange> {
    val before = current?.let { textsOf(it).toMap() }.orEmpty()
    val kind = FieldChange(Field.Kind, current?.kind?.word, wanted.kind.word).takeIf { it.before != it.after }
    val value = FieldChange(Field.Value, null, null).takeIf { current?.value != wanted.value }
    val texts = textsOf(wanted).filter { (field, text) -> text != before[field].orEmpty() }
        .map { (field, text) -> FieldChange(field, before[field]?.ifEmpty { null }, text) }
    return listOfNotNull(kind, value) + texts
}
