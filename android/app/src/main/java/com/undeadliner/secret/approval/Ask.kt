package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.VaultEntry
import com.undeadliner.secret.vault.entryOf
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** What a program on a computer wants, in its own words. */
data class Ask(val program: String, val reason: String, val askedAt: Long, val action: Action)

sealed interface Action {
    data class Read(val names: List<String>) : Action
    data object ListNames : Action
    data class Save(val entry: VaultEntry) : Action

    /** An entry with fields this version cannot show: the owner would confirm something unseen, so it can only be refused. */
    data class SaveUnknown(val name: String, val fields: List<String>) : Action
}

private const val MAX_PROGRAM = 100
private const val MAX_REASON = 500
private const val MAX_NAMES = 50
private const val MAX_NAME = 200

private fun textOf(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

private fun namesOf(value: JsonElement?): List<String>? = (value as? JsonArray)?.let { list ->
    list.mapNotNull(::textOf).filter { it.length in 1..MAX_NAME }.takeIf { it.size in 1..MAX_NAMES && it.size == list.size }
}

private fun saveOf(entry: VaultEntry): Action =
    entry.extra.fields.keys.let { unknown -> if (unknown.isEmpty()) Action.Save(entry) else Action.SaveUnknown(entry.name, unknown.toList()) }

private fun actionOf(ask: JsonObject): Action? = when (textOf(ask["action"])) {
    "read" -> namesOf(ask["names"])?.let(Action::Read)
    "list" -> Action.ListNames
    "save" -> (ask["entry"] as? JsonObject)?.let(::entryOf)?.takeIf { it.name.length in 1..MAX_NAME }?.let(::saveOf)
    else -> null
}

private fun askOf(ask: JsonObject): Ask? {
    val program = textOf(ask["program"])?.takeIf { it.length <= MAX_PROGRAM } ?: return null
    val reason = textOf(ask["reason"])?.takeIf { it.length in 1..MAX_REASON } ?: return null
    val askedAt = (ask["askedAt"] as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull?.takeIf { it >= 0 } ?: return null
    return actionOf(ask)?.let { Ask(program, reason, askedAt, it) }
}

/** `null` for anything of another shape. */
fun decodeAsk(body: ByteArray): Ask? = try {
    (Json.parseToJsonElement(body.decodeToString()) as? JsonObject)?.let(::askOf)
} catch (_: SerializationException) {
    null
}
