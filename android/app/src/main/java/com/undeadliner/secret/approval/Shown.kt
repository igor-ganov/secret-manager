package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.VaultEntry

private const val MAX_SHOWN = 500

/* Marks of direction or without a width, and letters that draw nothing, could make one name look like another. They become
 * a space, not nothing: a name with one inside must not look like the name without it. The second line are the members of
 * Default_Ignorable_Code_Point outside Cf, because Java's expressions do not know that property; U+2800 is an empty letter too. */
private const val HIDDEN = """\p{Cntrl}\p{Cf}\p{Zl}\p{Zp}\x{2800}""" +
    """\x{34F}\x{115F}\x{1160}\x{17B4}\x{17B5}\x{180B}-\x{180F}\x{2065}\x{3164}\x{FE00}-\x{FE0F}\x{FFA0}\x{FFF0}-\x{FFF8}\x{E0000}-\x{E0FFF}"""
/* With every kind of space: a long run of them would push the words after it onto a line that looks like the application's own. */
private val GAPS = Regex("[$HIDDEN\\p{Zs}]+")
private val INVISIBLE_IN_LINES = Regex("[$HIDDEN&&[^\n]]+")

private fun cut(text: String): String =
    if (text.length > MAX_SHOWN) text.take(MAX_SHOWN).dropLastWhile(Char::isHighSurrogate) + "…" else text

/** A text that a computer may have written, for one line of the screen: a line end could draw a second field. */
fun shown(text: String): String = cut(text.replace(GAPS, " ").trim())

/** The same where lines are expected and nothing below can be mistaken: the description on the page of an entry. */
fun shownLines(text: String): String = text.replace(INVISIBLE_IN_LINES, " ").trim()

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
