package com.undeadliner.secret.pairing

import com.undeadliner.secret.SoftwarePair
import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.crypto.DevicePair
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.unwrapForDevice
import com.undeadliner.secret.number
import com.undeadliner.secret.text
import com.undeadliner.secret.vault.KIND_DEVICE
import com.undeadliner.secret.vault.MemoryTransport
import com.undeadliner.secret.vault.Refusal
import com.undeadliner.secret.vault.StoredKey
import com.undeadliner.secret.vault.VaultCommit
import com.undeadliner.secret.vault.VaultTransport
import com.undeadliner.secret.vault.RemoteVault
import com.undeadliner.secret.vectorPair
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    private val text = Vectors.pairing.text("text")
    private val pairId = Vectors.pairing.text("keyId")
    private val transport = MemoryTransport(Vectors.remote)

    /** The phone as the connecting code sees it. */
    private class FakePhone(var unlocks: Boolean = true) : PhoneKeys {
        val pair: SoftwarePair = vectorPair()
        val made: MutableList<String> = mutableListOf()
        val forgotten: MutableList<String> = mutableListOf()
        val remembered: MutableList<ConnectedDevice> = mutableListOf()

        override suspend fun create(keyId: String): DevicePair = pair.also { made += keyId }
        override suspend fun askOwner(): Boolean = unlocks
        override suspend fun remember(device: ConnectedDevice, answer: RemoteVault) {
            remembered += device
        }
        override suspend fun forget(keyId: String) {
            forgotten += keyId
        }
    }

    private fun way(from: String = text): WayIn = WayIn.Code(checkNotNull(parsePairingCode(from)))

    @Test
    fun `reads the code the computer shows`() {
        val code = checkNotNull(parsePairingCode(" $text\n"))
        assertEquals(Vectors.vaultId, code.vaultId)
        assertEquals(pairId, code.pairId)
        assertArrayEquals(Vectors.pairing.bytes("secret"), code.secret)
        assertEquals(Vectors.remote.revision, code.revision)
        assertFalse(code.toString().contains(Vectors.pairing.text("secret")))
    }

    @Test
    fun `other texts are not codes`() {
        val fields = text.substringAfter('#').split(".")
        fun with(index: Int, value: String): String =
            text.substringBefore('#') + "#" + fields.mapIndexed { at, field -> if (at == index) value else field }.joinToString(".")
        listOf(
            "", "hello", text.dropLast(2), "$text.1", with(0, "v2"), with(1, "short"), with(2, "a b"), with(3, "AAAA"), with(4, "-1"), with(4, "x"),
            with(4, "99999999999999999999"), text.replace("https://", "http://"), text.replace("secret.undeadliner.com", "other.test"), text.replace("/pair#", "/other#"),
        ).forEach { assertNull(it, parsePairingCode(it)) }
    }

    @Test
    fun `connects by the code and removes the pairing copy last`() = runTest {
        val phone = FakePhone()
        val outcome = connectPhone(way(), transport, phone, "Phone") as ConnectOutcome.Connected
        assertTrue(outcome.vaultKey.sameAs(Vectors.vaultKey()))
        assertEquals(7, outcome.vault.entries.size)
        val device = phone.remembered.single()
        assertEquals(listOf(device.keyId), phone.made)
        assertEquals(listOf("add ${device.keyId}", "remove $pairId"), transport.log)
        val row = checkNotNull(transport.state).keys.single { it.keyId == device.keyId }
        assertEquals("Phone" to KIND_DEVICE, row.label to row.kind)
        assertTrue(checkNotNull(unwrapForDevice(Vectors.vaultId, phone.pair, checkNotNull(fromBase64url(row.wrapped)))).sameAs(Vectors.vaultKey()))
        assertTrue(checkNotNull(transport.state).keys.none { it.keyId == pairId })
        assertEquals(emptyList<String>(), phone.forgotten)
    }

    @Test
    fun `connects by the recovery key and removes nothing`() = runTest {
        val outcome = connectPhone(WayIn.Paper(Vectors.recovery.bytes("key")), transport, FakePhone(), "Phone")
        assertTrue(outcome is ConnectOutcome.Connected)
        assertEquals(1, transport.log.size)
    }

    private suspend fun failure(way: WayIn = way(), phone: FakePhone = FakePhone(), to: VaultTransport = transport): ConnectFailure =
        (connectPhone(way, to, phone, "Phone") as ConnectOutcome.Failed).why.also {
            assertEquals(emptyList<ConnectedDevice>(), phone.remembered)
            assertEquals(phone.made, phone.forgotten)
        }

    /** The phone removes no key but the pairing one; a row without its Keystore key opens nothing. */
    private fun assertOnlyOwnRowAdded() {
        assertEquals(Vectors.remote.keys, checkNotNull(transport.state).keys.dropLast(1))
        assertTrue(transport.log.none { it.startsWith("remove") })
    }

    @Test
    fun `refuses a server that is behind the code`() = runTest {
        transport.state = Vectors.before
        assertEquals(ConnectFailure.Vault(Refusal.RolledBack), failure())
        assertEquals(emptyList<String>(), transport.log)
    }

    @Test
    fun `refuses a used code, a wrong secret, another vault and a wrong recovery key`() = runTest {
        assertEquals(ConnectFailure.WrongKey, failure(WayIn.Paper(ByteArray(32))))
        val (_, vaultId, _, secret, revision) = text.substringAfter('#').split(".")
        val start = text.substringBefore('#')
        assertEquals(ConnectFailure.CodeUsed, failure(way("$start#v1.$vaultId.gone.$secret.$revision")))
        assertEquals(ConnectFailure.CodeUsed, failure(way("$start#v1.$vaultId.${Vectors.device.text("keyId")}.$secret.$revision")))
        assertEquals(ConnectFailure.CodeUsed, failure(way("$start#v1.other-vault-000000.$pairId.$secret.$revision")))
        assertEquals(ConnectFailure.WrongKey, failure(way("$start#v1.$vaultId.$pairId.${"A".repeat(43)}.$revision")))
        transport.state = null
        assertEquals(ConnectFailure.Vault(Refusal.NoVault), failure())
        assertEquals(emptyList<String>(), transport.log)
    }

    @Test
    fun `a refused fingerprint leaves no key on the server`() = runTest {
        assertEquals(ConnectFailure.OwnerRefused, failure(phone = FakePhone(unlocks = false)))
        assertEquals(Vectors.remote, transport.state)
    }

    @Test
    fun `keys of kinds that are not known yet do not matter`() = runTest {
        transport.state = Vectors.remote.copy(keys = Vectors.remote.keys + StoredKey("new", "hologram", "later", "x"))
        assertTrue(connectPhone(way(), transport, FakePhone(), "Phone") is ConnectOutcome.Connected)
    }

    @Test
    fun `a copy that came back different is not used, and the code stays usable`() = runTest {
        val lying = object : VaultTransport by transport {
            override suspend fun load(): RemoteVault? = transport.load()?.let { answer ->
                answer.copy(keys = answer.keys.map { if (it.label == "Phone") it.copy(wrapped = "AAAA") else it })
            }
        }
        assertEquals(ConnectFailure.NotVerified, failure(to = lying))
        assertOnlyOwnRowAdded()
    }

    @Test
    fun `a broken connection halfway leaves nothing on the phone`() {
        val phone = FakePhone()
        val broken = object : VaultTransport by transport {
            private var loads = 0
            override suspend fun load(): RemoteVault? {
                loads += 1
                return if (loads == 1) transport.load() else throw IOException("offline")
            }
        }
        assertThrows(IOException::class.java) { runBlocking { connectPhone(way(), broken, phone, "Phone") } }
        assertOnlyOwnRowAdded()
        assertEquals(phone.made, phone.forgotten)
    }

    @Test
    fun `a pairing copy that could not be removed does not undo the connection`() = runTest {
        val stubborn = object : VaultTransport by transport {
            override suspend fun removePairing(pairId: String): Boolean = throw IOException("offline")
        }
        assertTrue(connectPhone(way(), stubborn, FakePhone(), "Phone") is ConnectOutcome.Connected)
    }

    @Test
    fun `a long phone name fits the server's limit`() = runTest {
        connectPhone(way(), transport, FakePhone(), "x".repeat(300))
        assertEquals(100, checkNotNull(transport.state).keys.last().label.length)
        assertEquals(1, checkNotNull(transport.state).keys.count { it.label.isBlank() || it.label.startsWith("x") })
    }
}
