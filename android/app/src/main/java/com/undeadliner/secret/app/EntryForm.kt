package com.undeadliner.secret.app

import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.EntryValue
import com.undeadliner.secret.vault.ExtraFields
import com.undeadliner.secret.vault.VaultEntry

enum class FormProblem { NoName, NoValue, TooLarge }

/** What the owner types. [value] is `null` when the entry holds a file, which is not changed here. */
data class EntryForm(
    val name: String = "",
    val kind: EntryKind = EntryKind.Password,
    val value: String? = "",
    val description: String = "",
    val group: String = "",
    val login: String = "",
    val address: String = "",
    val expires: String = "",
)

fun formOf(entry: VaultEntry): EntryForm = entry.run {
    EntryForm(name, kind, value.text(), description, group, login.orEmpty(), address.orEmpty(), expires.orEmpty())
}

fun EntryForm.problems(): Set<FormProblem> = setOfNotNull(
    FormProblem.NoName.takeIf { name.isBlank() },
    FormProblem.NoValue.takeIf { value?.isBlank() == true },
    FormProblem.TooLarge.takeIf { value != null && EntryValue.of(value).size > EntryValue.MAX_SIZE },
)

private fun typed(text: String, before: String?): String = if (text == before) text else text.trim()

private fun optional(text: String, before: String?): String? =
    if (text == before.orEmpty()) before else text.trim().ifEmpty { null }

/** An untouched field keeps its bytes, spaces and line ends included. */
fun EntryForm.toEntry(original: VaultEntry?): VaultEntry = VaultEntry(
    name = typed(name, original?.name),
    kind = kind,
    value = original?.value?.takeIf { it.text() == value } ?: EntryValue.of(value.orEmpty()),
    description = typed(description, original?.description),
    group = typed(group, original?.group),
    login = optional(login, original?.login),
    address = optional(address, original?.address),
    expires = optional(expires, original?.expires),
    extra = original?.extra ?: ExtraFields(),
)
