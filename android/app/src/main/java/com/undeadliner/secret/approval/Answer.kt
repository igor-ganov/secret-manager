package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.VaultEntry
import com.undeadliner.secret.vault.fieldsOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What became of one asked name. */
sealed interface ReadItem {
    val asked: String

    data class Given(override val asked: String, val entry: VaultEntry) : ReadItem
    data class Refused(override val asked: String) : ReadItem

    /** The answer had no room left for it; asked for alone it fits. */
    data class TooLarge(override val asked: String) : ReadItem
}

sealed interface Answer {
    data object Refused : Answer
    data class Read(val items: List<ReadItem>) : Answer
    data class Names(val entries: List<OpenedEntry>) : Answer
    data class Saved(val name: String) : Answer
    data class SignedIn(val code: String) : Answer

    /** The link itself is on the provider's page alone (AP-7.3). */
    data object LinkMade : Answer

    /** The owner's device at the terminal, which the computer may trust from now on (AP-9.4). */
    data class Terminal(val account: String, val device: String, val key: String) : Answer
}

private val YES = JsonPrimitive(true)

private fun json(vararg fields: Pair<String, JsonElement>): JsonObject = JsonObject(mapOf(*fields))

private fun written(item: ReadItem): JsonObject = JsonPrimitive(item.asked).let { asked ->
    when (item) {
        is ReadItem.Given -> json("asked" to asked, "entry" to fieldsOf(item.entry))
        is ReadItem.Refused -> json("asked" to asked, "refused" to YES)
        is ReadItem.TooLarge -> json("asked" to asked, "tooLarge" to YES)
    }
}

/** Names, groups and descriptions; never a value (AP-2.2). */
private fun listed(entry: VaultEntry): JsonObject = json(
    "name" to JsonPrimitive(entry.name),
    "group" to JsonPrimitive(entry.group),
    "description" to JsonPrimitive(entry.description),
    "kind" to JsonPrimitive(entry.kind.word),
)

fun encodeAnswer(answer: Answer): ByteArray = when (answer) {
    Answer.Refused -> json("kind" to JsonPrimitive("refused"))
    is Answer.Read -> json("kind" to JsonPrimitive("read"), "items" to JsonArray(answer.items.map(::written)))
    is Answer.Names -> json("kind" to JsonPrimitive("list"), "items" to JsonArray(answer.entries.map { listed(it.entry) }))
    is Answer.Saved -> json("kind" to JsonPrimitive("saved"), "name" to JsonPrimitive(answer.name))
    is Answer.SignedIn -> json("kind" to JsonPrimitive("signed-in"), "code" to JsonPrimitive(answer.code))
    Answer.LinkMade -> json("kind" to JsonPrimitive("link-made"))
    is Answer.Terminal -> json("kind" to JsonPrimitive("terminal"), "account" to JsonPrimitive(answer.account), "device" to JsonPrimitive(answer.device), "key" to JsonPrimitive(answer.key))
}.toString().encodeToByteArray()

/* 1,900,000 characters of base64url, less the IV, the tag and the padding. */
private const val MAX_ANSWER = 1_900_000 / 4 * 3 - 512

/** Gives what fits, in the order asked, and marks the rest. */
fun fitted(items: List<ReadItem>, max: Int = MAX_ANSWER): Answer.Read =
    Answer.Read(items.fold(emptyList()) { kept, item ->
        val rest = items.drop(kept.size + 1).map { if (it is ReadItem.Given) ReadItem.TooLarge(it.asked) else it }
        kept + if (item is ReadItem.Given && encodeAnswer(Answer.Read(kept + item + rest)).size > max) ReadItem.TooLarge(item.asked) else item
    })
