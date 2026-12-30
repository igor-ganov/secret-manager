package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.VaultEntry
import com.undeadliner.secret.vault.entryOf
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** What a program on a computer wants, in its own words. */
data class Ask(val program: String, val reason: String, val askedAt: Long, val action: Action)

sealed interface Action {
    data class Read(val names: List<String>) : Action
    data object ListNames : Action
    data class Save(val entry: VaultEntry) : Action

    /**
     * An entry that can only be refused: with [fields] this version cannot show, or without a value, or with a name that does not
     * look like what it is.
     */
    data class SaveUnfit(val name: String, val fields: List<String>) : Action

    /**
     * A sign-in of its own for the program that made [codeChallenge], to [services] and [permissions] and nothing else, for [hours] (AP-6).
     * [request] is its id at the provider; [machine] is there the first time, when the provider does not know the computer yet.
     */
    data class SignIn(
        val codeChallenge: String,
        val services: List<String>,
        val permissions: List<String>,
        val hours: Int,
        val request: String,
        val machine: String? = null,
    ) : Action

    /** A sign-in that can only be refused: this version has no words for [unknown] permissions (AP-6.8). */
    data class SignInUnfit(val services: List<String>, val unknown: List<String>) : Action

    /** A link for a member's new device, by the id of the [request] at the provider; whose it is only the provider says (AP-7). */
    data class MemberLink(val request: String) : Action

    /** This computer wants into the owner's terminal, under its [key] and [login] there. [pinned] says which owner it trusts already (AP-9). */
    data class Terminal(val computer: String, val key: String, val login: String, val pinned: String? = null) : Action

    /** A kind this version does not know: a newer one may (AP-6.7). It can only be refused. */
    data object Unknown : Action
}

private const val MAX_PROGRAM = 100
private const val MAX_REASON = 500
private const val MAX_NAMES = 50
private const val MAX_NAME = 200

private fun textOf(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

private fun namesOf(value: JsonElement?): List<String>? = (value as? JsonArray)?.let { list ->
    list.mapNotNull(::textOf).filter { it.length in 1..MAX_NAME }.takeIf { it.size in 1..MAX_NAMES && it.size == list.size }
}

private fun textsOf(value: JsonElement?): List<String>? = (value as? JsonArray)?.let { list -> list.mapNotNull(::textOf).takeIf { it.size == list.size } }

private fun hoursOf(value: JsonElement?): Int? = (value as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.intOrNull?.takeIf { it in 1..MAX_HOURS }

private fun signInOf(ask: JsonObject): Action? {
    val challenge = textOf(ask["codeChallenge"])?.takeIf(::isCodeChallenge) ?: return null
    val services = textsOf(ask["resources"])?.takeIf(::areServices) ?: return null
    val permissions = textsOf(ask["permissions"])?.takeIf(::arePermissions) ?: return null
    val hours = hoursOf(ask["hours"]) ?: return null
    val request = textOf(ask["request"])?.takeIf(::isRequestId) ?: return null
    val machine = textOf(ask["machine"])?.takeIf(::isCodeChallenge)
    val unknown = permissions.filterNot(::isKnownPermission)
    return when {
        "machine" in ask && machine == null -> null
        services.isEmpty() && permissions.isEmpty() -> null
        unknown.isNotEmpty() -> Action.SignInUnfit(services, unknown)
        else -> Action.SignIn(challenge, services, permissions, hours, request, machine)
    }
}

private fun saveOf(entry: VaultEntry): Action {
    val unknown = entry.extra.fields.keys.toList()
    val isFit = unknown.isEmpty() && entry.value.size > 0 && entry.name == shown(entry.name)
    return if (isFit) Action.Save(entry) else Action.SaveUnfit(entry.name, unknown)
}

private fun terminalOf(ask: JsonObject): Action? {
    val computer = textOf(ask["computer"])?.takeIf(::isTerminalId) ?: return null
    val key = textOf(ask["key"])?.takeIf(::isHash) ?: return null
    val login = textOf(ask["login"])?.takeIf(::isHash) ?: return null
    val pinned = textOf(ask["pinned"])?.takeIf(::isHash)
    return if ("pinned" in ask && pinned == null) null else Action.Terminal(computer, key, login, pinned)
}

private fun actionOf(ask: JsonObject): Action? = when (textOf(ask["action"])) {
    null -> null
    "read" -> namesOf(ask["names"])?.let(Action::Read)
    "list" -> Action.ListNames
    "save" -> (ask["entry"] as? JsonObject)?.let(::entryOf)?.takeIf { it.name.length <= MAX_NAME }?.let(::saveOf)
    "sign-in" -> signInOf(ask)
    "member-link" -> textOf(ask["request"])?.takeIf(::isRequestId)?.let(Action::MemberLink)
    "terminal" -> terminalOf(ask)
    else -> Action.Unknown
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
