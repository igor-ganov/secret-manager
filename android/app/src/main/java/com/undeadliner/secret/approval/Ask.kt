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
}

private fun textOf(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

private fun namesOf(value: JsonElement?): List<String>? = (value as? JsonArray)?.let { list ->
    list.mapNotNull(::textOf).filter(String::isNotEmpty).takeIf { it.isNotEmpty() && it.size == list.size }
}

private fun actionOf(ask: JsonObject): Action? = when (textOf(ask["action"])) {
    "read" -> namesOf(ask["names"])?.let(Action::Read)
    "list" -> Action.ListNames
    "save" -> (ask["entry"] as? JsonObject)?.let(::entryOf)?.let(Action::Save)
    else -> null
}

private fun askOf(ask: JsonObject): Ask? {
    val program = textOf(ask["program"]) ?: return null
    val reason = textOf(ask["reason"])?.takeIf(String::isNotEmpty) ?: return null
    val askedAt = (ask["askedAt"] as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull?.takeIf { it >= 0 } ?: return null
    return actionOf(ask)?.let { Ask(program, reason, askedAt, it) }
}

/** `null` for anything of another shape. */
fun decodeAsk(body: ByteArray): Ask? = try {
    (Json.parseToJsonElement(body.decodeToString()) as? JsonObject)?.let(::askOf)
} catch (_: SerializationException) {
    null
}
