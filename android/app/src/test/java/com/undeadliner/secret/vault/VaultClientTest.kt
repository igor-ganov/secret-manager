package com.undeadliner.secret.vault

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.approval.sealedApproval
import com.undeadliner.secret.part
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import com.undeadliner.secret.bytes
import com.undeadliner.secret.vectorPair
import com.undeadliner.secret.crypto.WrappingKind
import com.undeadliner.secret.crypto.WrappingSecret
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.wrapForDevice
import com.undeadliner.secret.crypto.wrapVaultKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultClientTest {
    private val transport = MemoryTransport(Vectors.remote)
    private val seen = MemorySeen()
    private val kept = mutableListOf<RemoteVault>()
    private val client = client(transport, seen)
    private val note = VaultEntry("New", EntryKind.Note, EntryValue.of("text"), "about", "Home")

    private fun client(to: VaultTransport, seen: SeenRevision): VaultClient =
        VaultClient(to, Vectors.vaultKey(), Vectors.vaultId, seen) { kept += it }

    private fun put(id: String, entry: VaultEntry): (List<OpenedEntry>) -> Plan =
        { Plan.Change(listOf(EntryEdit.Put(id, entry))) }

    private suspend fun entries(): Map<String, OpenedEntry> =
        (client.open() as OpenedVault.Ok).entries.associateBy(OpenedEntry::entryId)

    /** The other device: a second client on the same server. */
    private suspend fun otherDevice(plan: (List<OpenedEntry>) -> Plan) {
        val elsewhere = MemoryTransport(transport.state)
        client(elsewhere, MemorySeen()).update(plan)
        transport.state = elsewhere.state
    }

    @Test
    fun `adds, changes and removes`() = runTest {
        assertTrue(client.update(put("new", note)) is UpdateOutcome.Saved)
        assertEquals(OpenedEntry("new", 1, note), entries()["new"])
        client.update(put("new", note.copy(name = "Renamed")))
        assertEquals(OpenedEntry("new", 2, note.copy(name = "Renamed")), entries()["new"])
        client.update { Plan.Change(listOf(EntryEdit.Remove("new"))) }
        assertNull(entries()["new"])
        assertEquals(Vectors.remote.revision + 3, seen.highest)
        assertEquals(transport.state, kept.last())
    }

    @Test
    fun `plans again on the new state when another device was faster`() = runTest {
        val others = listOf("a", "b").iterator()
        val changed = Vectors.remote.entries.first().entryId
        transport.beforeCommit = {
            if (others.hasNext()) {
                val id = others.next()
                kotlinx.coroutines.runBlocking { otherDevice(put(id, note.copy(name = id))) }
            }
        }
        val seenByPlan = mutableListOf<Int>()
        val outcome = client.update { current ->
            seenByPlan += current.size
            put(changed, current.first { it.entryId == changed }.entry.copy(group = "Moved"))(current)
        }
        assertTrue(outcome is UpdateOutcome.Saved)
        assertEquals(listOf(7, 8, 9), seenByPlan)
        assertEquals(setOf("a", "b"), entries().keys.intersect(setOf("a", "b")))
        assertEquals("Moved", entries()[changed]?.entry?.group)
    }

    @Test
    fun `gives up after five attempts`() = runTest {
        transport.beforeCommit = { kotlinx.coroutines.runBlocking { otherDevice(put("other", note)) } }
        assertEquals(UpdateOutcome.Busy, client.update(put("mine", note)))
        assertEquals(5, transport.commits)
        assertNull(entries()["mine"])
    }

    @Test
    fun `says saved only after the server has given the same entry back`() = runTest {
        val forgetful = object : VaultTransport by transport {
            override suspend fun commit(commit: VaultCommit): Boolean = true
        }
        assertEquals(UpdateOutcome.NotVerified, client(forgetful, MemorySeen()).update(put("new", note)))
        val breaking = object : VaultTransport by transport {
            private var isCommitted = false
            override suspend fun commit(commit: VaultCommit): Boolean = transport.commit(commit).also { isCommitted = it }
            override suspend fun load(): RemoteVault? = if (isCommitted) throw java.io.IOException("offline") else transport.load()
        }
        val seen = MemorySeen()
        assertEquals(UpdateOutcome.NotVerified, client(breaking, seen).update(put("new", note)))
        /* Or the phone would refuse its own copy without a network. */
        assertEquals(seen.get(), kept.last().revision)
    }

    @Test
    fun `another device may write between the change and the check`() = runTest {
        val other = client(transport, MemorySeen())
        fun busyAfter(work: EntryEdit) = object : VaultTransport by transport {
            override suspend fun commit(commit: VaultCommit): Boolean =
                transport.commit(commit).also { other.update { Plan.Change(listOf(work)) } }
        }
        listOf(
            EntryEdit.Put("theirs", note.copy(name = "theirs")),
            EntryEdit.Put("new", note.copy(description = "newer")),
            EntryEdit.Remove("new"),
        ).forEach { assertTrue(client(busyAfter(it), MemorySeen()).update(put("new", note)) is UpdateOutcome.Saved) }
    }

    @Test
    fun `an entry the server would not take is not sent`() = runTest {
        val largest = note.copy(value = EntryValue(ByteArray(EntryValue.MAX_SIZE)))
        assertTrue(client.update(put("large", largest)) is UpdateOutcome.Saved)
        assertEquals(UpdateOutcome.Stopped(StopReason.TooLarge), client.update(put("larger", largest.copy(description = "x".repeat(60_000)))))
        assertEquals(UpdateOutcome.Stopped(StopReason.TooLarge), client.update(put("larger", note.copy(value = EntryValue(ByteArray(EntryValue.MAX_SIZE + 1))))))
        assertEquals(1, transport.commits)
    }

    @Test
    fun `a stored entry that is not the one sent is not called saved`() = runTest {
        val other = client(transport, MemorySeen())
        val replacing = object : VaultTransport by transport {
            override suspend fun commit(commit: VaultCommit): Boolean = transport.commit(commit).also {
                other.update { Plan.Change(listOf(EntryEdit.Remove("new"))) }
                other.update { Plan.Change(listOf(EntryEdit.Put("new", note.copy(name = "another")))) }
            }
        }
        assertEquals(UpdateOutcome.NotVerified, client(replacing, MemorySeen()).update(put("new", note)))
    }

    @Test
    fun `refuses a server that goes back, and keeps nothing of it`() = runTest {
        client.open()
        transport.state = Vectors.before
        assertEquals(OpenedVault.Refused(Refusal.RolledBack), client.open())
        assertEquals(UpdateOutcome.Refused(Refusal.RolledBack), client.update(put("new", note)))
        assertEquals(0, transport.commits)
        assertEquals(listOf(Vectors.remote), kept)
    }

    @Test
    fun `no vault, a stopped plan and an empty plan send nothing`() = runTest {
        assertEquals(UpdateOutcome.Stopped(StopReason.NameTaken), client.update { Plan.Stop(StopReason.NameTaken) })
        assertTrue(client.update { Plan.Change(emptyList()) } is UpdateOutcome.Saved)
        transport.state = null
        assertEquals(UpdateOutcome.Refused(Refusal.NoVault), client.update(put("new", note)))
        assertEquals(0, transport.commits)
    }

    /** Read by scripts/android/check-seals.ts, which opens it with the TypeScript. */
    @Test
    fun `writes what it sealed for the TypeScript to open`() = runTest {
        val file = VaultEntry("Из телефона", EntryKind.File, EntryValue(byteArrayOf(-1, 0, -61, 40)), "", "")
        client.update { current ->
            Plan.Change(
                listOf(
                    EntryEdit.Put("kotlin-1", file),
                    EntryEdit.Put(current.first().entryId, current.first().entry.copy(description = "\"Новое\" \\ описание")),
                    EntryEdit.Remove(current.last().entryId),
                ),
            )
        }
        val key = Vectors.vaultKey()
        val id = Vectors.vaultId
        val pairing = wrapVaultKey(WrappingSecret(WrappingKind.Pairing, id, Vectors.pairing.bytes("secret")), key)
        val recovery = wrapVaultKey(WrappingSecret(WrappingKind.Recovery, id, Vectors.recovery.bytes("key")), key)
        val device = checkNotNull(wrapForDevice(id, vectorPair().publicKey, key))
        val sealed = Vectors.all + mapOf(
            "remote" to Json.encodeToJsonElement(checkNotNull(transport.state)),
            "entries" to JsonArray(entries().values.map(::plain)),
            "pairing" to JsonObject(Vectors.pairing + ("wrapped" to JsonPrimitive(toBase64url(pairing)))),
            "recovery" to JsonObject(Vectors.all.part("recovery") + ("wrapped" to JsonPrimitive(toBase64url(recovery)))),
            "device" to JsonObject(Vectors.device + ("wrapped" to JsonPrimitive(toBase64url(device)))),
            "approval" to sealedApproval(),
        )
        File(checkNotNull(System.getProperty("sealed.by.kotlin"))).writeText(JsonObject(sealed).toString())
    }

    private fun plain(opened: OpenedEntry): JsonElement =
        JsonObject(Json.parseToJsonElement(encodeEntry(opened.entry).decodeToString()) as JsonObject + ("entryId" to JsonPrimitive(opened.entryId)))
}
