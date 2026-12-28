package com.undeadliner.secret.vault

import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.toBase64url
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
enum class EntryKind(val word: String) {
    @SerialName("password")
    Password("password"),

    @SerialName("key")
    Key("key"),

    @SerialName("file")
    File("file"),

    @SerialName("note")
    Note("note"),
}

/** The secret itself, as bytes. It never shows up in a text about the entry. */
class EntryValue(private val raw: ByteArray) {
    val size: Int get() = raw.size

    fun bytes(): ByteArray = raw.copyOf()

    /** `null` when this is not a text a person can read on a screen: a file, or something very long. */
    fun text(): String? = if (raw.size > MAX_SHOWN) null else decoded()?.takeUnless { it.any(::isUnreadable) }

    private fun decoded(): String? = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    override fun equals(other: Any?): Boolean = other is EntryValue && raw.contentEquals(other.raw)
    override fun hashCode(): Int = raw.contentHashCode()
    override fun toString(): String = "EntryValue($size bytes)"

    companion object {
        const val MAX_SIZE: Int = 1024 * 1024
        const val MAX_SHOWN: Int = 20_000

        fun of(text: String): EntryValue = EntryValue(text.encodeToByteArray())

        private fun isUnreadable(character: Char): Boolean = character.isISOControl() && character !in "\t\n\r"
    }
}

/** Fields of a newer client that this version does not know: kept and written back as they came, never shown. */
class ExtraFields(val fields: JsonObject = JsonObject(emptyMap())) {
    override fun equals(other: Any?): Boolean = other is ExtraFields && fields == other.fields
    override fun hashCode(): Int = fields.hashCode()
    override fun toString(): String = "ExtraFields(${fields.size})"
}

/** The description says what the entry opens and why it exists. */
data class VaultEntry(
    val name: String,
    val kind: EntryKind,
    val value: EntryValue,
    val description: String,
    val group: String,
    val login: String? = null,
    val address: String? = null,
    val expires: String? = null,
    val extra: ExtraFields = ExtraFields(),
)

@Serializable
private data class WrittenEntry(
    val name: String,
    val kind: EntryKind,
    val value: String,
    val description: String,
    val group: String,
    val login: String? = null,
    val address: String? = null,
    val expires: String? = null,
)

private val KNOWN = setOf("name", "kind", "value", "description", "group", "login", "address", "expires")

private val json = Json { ignoreUnknownKeys = true }

/** Absent fields are left out: the other clients do not accept `null`. */
fun fieldsOf(entry: VaultEntry): JsonObject {
    val known = entry.run { WrittenEntry(name, kind, toBase64url(value.bytes()), description, group, login, address, expires) }
    return JsonObject(entry.extra.fields + json.encodeToJsonElement(known).jsonObject)
}

fun entryOf(fields: JsonObject): VaultEntry? = try {
    val extra = ExtraFields(JsonObject(fields - KNOWN))
    json.decodeFromJsonElement<WrittenEntry>(fields).run {
        fromBase64url(value)?.let { VaultEntry(name, kind, EntryValue(it), description, group, login, address, expires, extra) }
    }
} catch (_: SerializationException) {
    null
}

fun encodeEntry(entry: VaultEntry): ByteArray = fieldsOf(entry).toString().encodeToByteArray()

fun decodeEntry(body: ByteArray): VaultEntry? = try {
    (json.parseToJsonElement(body.decodeToString()) as? JsonObject)?.let(::entryOf)
} catch (_: SerializationException) {
    null
}
