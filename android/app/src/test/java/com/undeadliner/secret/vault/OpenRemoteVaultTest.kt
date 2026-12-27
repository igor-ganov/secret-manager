package com.undeadliner.secret.vault

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.list
import com.undeadliner.secret.text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenRemoteVaultTest {
    private val key = Vectors.vaultKey()
    private val remote = Vectors.remote

    private fun open(from: RemoteVault, lastSeen: Long = 0, with: VaultKey = key): OpenedVault =
        openRemoteVault(with, from, Vectors.vaultId, lastSeen)

    @Test
    fun `opens a whole vault made by the TypeScript`() {
        val opened = open(remote, remote.revision) as OpenedVault.Ok
        val expected = Vectors.all.list("entries").map(kotlinx.serialization.json.JsonElement::jsonObject).associate { entry ->
            entry.text("entryId") to VaultEntry(
                name = entry.text("name"),
                kind = EntryKind.entries.first { it.word == entry.text("kind") },
                value = EntryValue(entry.bytes("value")),
                description = entry.text("description"),
                group = entry.text("group"),
                login = entry["login"]?.jsonPrimitive?.content,
                address = entry["address"]?.jsonPrimitive?.content,
                expires = entry["expires"]?.jsonPrimitive?.content,
            )
        }
        assertEquals(expected, opened.entries.associate { it.entryId to it.entry })
    }

    @Test
    fun `an older state than the phone has seen is refused`() {
        assertEquals(OpenedVault.Refused(Refusal.RolledBack), open(Vectors.before, remote.revision))
    }

    @Test
    fun `rows that do not match the sealed list are refused`() {
        val (first, second) = remote.entries
        val lies = listOf(
            remote.copy(revision = remote.revision + 1),
            remote.copy(entries = remote.entries.drop(1)),
            remote.copy(entries = remote.entries + first.copy(entryId = "extra")),
            remote.copy(entries = remote.entries.drop(1) + second),
            remote.copy(entries = remote.entries.map { if (it == first) it.copy(version = it.version + 1) else it }),
            remote.copy(entries = remote.entries.map { if (it == first) it.copy(body = second.body) else it }),
            remote.copy(entries = remote.entries.map { if (it == first) it.copy(body = "?") else it }),
            remote.copy(entries = Vectors.before.entries),
        )
        lies.forEachIndexed { index, lie -> assertEquals("lie $index", OpenedVault.Refused(Refusal.Tampered), open(lie)) }
    }

    @Test
    fun `another key or a damaged list opens nothing`() {
        assertEquals(OpenedVault.Refused(Refusal.Unreadable), open(remote, with = VaultKey(ByteArray(32))))
        assertEquals(OpenedVault.Refused(Refusal.Unreadable), open(remote.copy(manifest = "?")))
        assertEquals(OpenedVault.Refused(Refusal.Unreadable), open(remote.copy(manifest = Vectors.remote.entries.first().body)))
    }

    @Test
    fun `an entry of another shape is not an entry`() {
        listOf("[]", "x", """{"name":"a"}""", """{"name":"a","kind":"other","value":"","description":"","group":""}""", """{"name":"a","kind":"note","value":"?","description":"","group":""}""")
            .forEach { assertNull(it, decodeEntry(it.encodeToByteArray())) }
    }

    @Test
    fun `fields this version does not know survive`() {
        val text = """{"name":"a","kind":"note","value":"eA","description":"","group":"","later":{"x":[1,null]},"tags":["b"]}"""
        val entry = checkNotNull(decodeEntry(text.encodeToByteArray()))
        val written = Json.parseToJsonElement(encodeEntry(entry.copy(name = "c")).decodeToString())
        assertEquals(Json.parseToJsonElement(text.replace("\"name\":\"a\"", "\"name\":\"c\"")), written)
        assertEquals(false, entry.toString().contains("later"))
    }

    @Test
    fun `an entry never shows its value in a text about it`() {
        val entry = VaultEntry("n", EntryKind.Password, EntryValue.of("hidden-value"), "", "")
        assertEquals(false, entry.toString().contains("hidden-value"))
    }
}
