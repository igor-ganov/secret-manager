package com.undeadliner.secret.vault

import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.toBase64url
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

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

private val json = Json { ignoreUnknownKeys = true }

/** Absent fields are left out: the other clients do not accept `null`. */
fun encodeEntry(entry: VaultEntry): ByteArray = json.encodeToString(
    entry.run { WrittenEntry(name, kind, toBase64url(value.bytes()), description, group, login, address, expires) },
).encodeToByteArray()

fun decodeEntry(body: ByteArray): VaultEntry? = try {
    json.decodeFromString<WrittenEntry>(body.decodeToString()).run {
        fromBase64url(value)?.let { VaultEntry(name, kind, EntryValue(it), description, group, login, address, expires) }
    }
} catch (_: SerializationException) {
    null
}
