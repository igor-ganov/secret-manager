package com.undeadliner.secret.pairing

import com.undeadliner.secret.SoftwarePair
import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.text
import com.undeadliner.secret.crypto.DevicePair
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.wrapForDevice
import com.undeadliner.secret.vault.KIND_DEVICE
import com.undeadliner.secret.vault.KIND_REQUEST
import com.undeadliner.secret.vault.MemoryTransport
import com.undeadliner.secret.vault.NotTheOwner
import com.undeadliner.secret.vault.Refusal
import com.undeadliner.secret.vault.RemoteVault
import com.undeadliner.secret.vault.SignInNeeded
import com.undeadliner.secret.vault.StoredKey
import com.undeadliner.secret.vault.VaultHttpError
import com.undeadliner.secret.vault.VaultTransport
import com.undeadliner.secret.vectorPair
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestAccessTest {
    private val transport = MemoryTransport(Vectors.remote)
    private val phone = FakePhone()
    private val publicKey = Vectors.device.bytes("publicKey")

    /** [onPoll] is what happens elsewhere between two looks at the server, by their number. */
    private class FakePhone(var unlocks: Boolean = true) : RequestingPhone {
        val pair: SoftwarePair = vectorPair()
        val keys: MutableSet<String> = mutableSetOf()
        val asked: MutableList<String> = mutableListOf()
        val remembered: MutableList<ConnectedDevice> = mutableListOf()
        val shown: MutableList<Pair<String, Boolean>> = mutableListOf()
        var kept: String? = null
        var polls: Int = 0
        var onPoll: (Int) -> Unit = {}

        override suspend fun pending(): String? = kept
        override suspend fun keepPending(keyId: String) {
            kept = keyId
        }
        override suspend fun dropPending() {
            kept?.let(keys::remove)
            kept = null
        }
        override suspend fun create(keyId: String): DevicePair = pair.also { keys += keyId }
        override suspend fun load(keyId: String): DevicePair? = pair.takeIf { keyId in keys }
        override suspend fun askOwner(): Boolean = unlocks.also { asked += "owner" }
        override suspend fun remember(device: ConnectedDevice, answer: RemoteVault) {
            remembered += device
        }
        override suspend fun waiting(fingerprint: String, isOffline: Boolean) {
            shown += fingerprint to isOffline
        }
        override suspend fun nextPoll() {
            polls += 1
            check(polls < 50) { "Waits for ever." }
            onPoll(polls)
        }
    }

    private fun rows(kind: String): List<StoredKey> = checkNotNull(transport.state).keys.filter { it.kind == kind }

    private fun drop(keyId: String) {
        transport.state = checkNotNull(transport.state).run { copy(keys = keys.filterNot { it.keyId == keyId }) }
    }

    /** The computer: the request goes, a copy of the key with the same id comes. */
    private fun approve(wrapped: ByteArray = checkNotNull(wrapForDevice(Vectors.vaultId, publicKey, Vectors.vaultKey()))) {
        val request = rows(KIND_REQUEST).last()
        drop(request.keyId)
        transport.state = checkNotNull(transport.state).run { copy(keys = keys + StoredKey(request.keyId, KIND_DEVICE, request.label, toBase64url(wrapped))) }
    }

    private suspend fun ask(to: VaultTransport = transport): ConnectOutcome = requestAccess(to, phone, "Phone")

    @Test
    fun `asks with its public key, waits and opens the vault when the computer agrees`() = runTest {
        phone.onPoll = { poll ->
            if (poll == 1) {
                val request = rows(KIND_REQUEST).single()
                assertEquals("Phone" to toBase64url(publicKey), request.label to request.wrapped)
                assertEquals(request.keyId, phone.kept)
                assertTrue("no fingerprint before the key is needed", phone.asked.isEmpty())
            }
            if (poll == 4) approve()
        }
        val outcome = ask() as ConnectOutcome.Connected
        assertTrue(outcome.vaultKey.sameAs(Vectors.vaultKey()))
        assertEquals(7, outcome.vault.entries.size)
        assertEquals(ConnectedDevice(Vectors.vaultId, rows(KIND_DEVICE).last().keyId, Vectors.remote.revision), phone.remembered.single())
        assertEquals(1, phone.asked.size)
        assertEquals(1, transport.log.size)
    }

    @Test
    fun `shows the start of the key's hash`() = runTest {
        phone.onPoll = { approve() }
        ask()
        assertEquals(fingerprintOf(publicKey), phone.shown.first().first)
        assertEquals("BA78 16BF 8F01 CFEA 4141", fingerprintOf("abc".encodeToByteArray()))
        assertEquals(Vectors.device.text("fingerprint"), fingerprintOf(Vectors.device.bytes("publicKey")))
    }

    @Test
    fun `goes on after a restart with the same request`() = runTest {
        phone.onPoll = { throw IllegalStateException("The process ends.") }
        assertThrows(IllegalStateException::class.java) { runBlocking { ask() } }
        phone.onPoll = { approve() }
        assertTrue(ask() is ConnectOutcome.Connected)
        assertEquals(1, transport.log.size)
    }

    @Test
    fun `a request whose key is gone is made anew`() = runTest {
        phone.kept = "lost"
        phone.onPoll = { approve() }
        assertTrue(ask() is ConnectOutcome.Connected)
        assertEquals(1, transport.log.size)
    }

    @Test
    fun `asks again under a new id only after three looks in a row without its row`() = runTest {
        var first = ""
        phone.onPoll = { poll ->
            when (poll) {
                1 -> rows(KIND_REQUEST).single().let { first = it.keyId; drop(it.keyId); hidden = it }
                3 -> transport.state = checkNotNull(transport.state).run { copy(keys = keys + checkNotNull(hidden)) }
                4 -> drop(first)
                6 -> assertEquals(1, transport.log.size)
                7 -> {
                    assertEquals(2, transport.log.size)
                    assertTrue(first != rows(KIND_REQUEST).single().keyId)
                    assertTrue("the old key is gone", first !in phone.keys)
                    approve()
                }
            }
        }
        assertTrue(ask() is ConnectOutcome.Connected)
    }

    private var hidden: StoredKey? = null

    @Test
    fun `a row that does not open says so, and the next try starts anew`() = runTest {
        phone.onPoll = { approve(ByteArray(125)) }
        assertEquals(ConnectOutcome.Failed(ConnectFailure.NotForThisPhone), ask())
        assertNull(phone.kept)
        assertEquals(emptyList<ConnectedDevice>(), phone.remembered)
        val other = checkNotNull(wrapForDevice("other-vault-000000", publicKey, Vectors.vaultKey()))
        phone.onPoll = { approve(other) }
        assertEquals(ConnectOutcome.Failed(ConnectFailure.NotForThisPhone), ask())
        assertEquals(2, transport.log.size)
    }

    @Test
    fun `a refused fingerprint keeps the request for the next try`() = runTest {
        phone.unlocks = false
        phone.onPoll = { approve() }
        assertEquals(ConnectOutcome.Failed(ConnectFailure.OwnerRefused), ask())
        phone.unlocks = true
        assertTrue(ask() is ConnectOutcome.Connected)
        assertEquals(1, transport.log.size)
    }

    @Test
    fun `an altered vault is refused and nothing is remembered`() = runTest {
        phone.onPoll = {
            approve()
            transport.state = checkNotNull(transport.state).run { copy(entries = entries.drop(1)) }
        }
        assertEquals(ConnectOutcome.Failed(ConnectFailure.Vault(Refusal.Tampered)), ask())
        assertEquals(emptyList<ConnectedDevice>(), phone.remembered)
    }

    @Test
    fun `no vault stops the waiting`() = runTest {
        transport.state = Vectors.remote
        phone.onPoll = { transport.state = null }
        assertEquals(ConnectOutcome.Failed(ConnectFailure.Vault(Refusal.NoVault)), ask())
    }

    private fun failing(error: IOException, times: Int = Int.MAX_VALUE) = object : VaultTransport by transport {
        private var left = times
        override suspend fun load(): RemoteVault? = if (left-- > 0) throw error else transport.load()
    }

    @Test
    fun `a lost network does not end the waiting or count as a missing row`() = runTest {
        phone.onPoll = { if (it == 6) approve() }
        assertTrue(ask(failing(IOException("offline"), times = 5)) is ConnectOutcome.Connected)
        assertEquals(1, transport.log.size)
        assertTrue(phone.shown.any { it.second })
        assertTrue(!phone.shown.last().second)
    }

    @Test
    fun `an ended sign-in and a wrong account end the waiting`() {
        listOf(SignInNeeded(), NotTheOwner()).forEach { error ->
            assertThrows(error.javaClass) { runBlocking { ask(failing(error)) } }
        }
    }

    @Test
    fun `a request the server does not take is not waited for`() {
        val old = object : VaultTransport by transport {
            override suspend fun addKey(key: StoredKey): Boolean = throw VaultHttpError(400)
        }
        assertThrows(VaultHttpError::class.java) { runBlocking { ask(old) } }
        assertNull(phone.kept)
    }
}
