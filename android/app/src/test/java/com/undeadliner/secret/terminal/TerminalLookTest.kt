package com.undeadliner.secret.terminal

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.approval.Answered
import com.undeadliner.secret.approval.Deed
import com.undeadliner.secret.approval.FakeComputer
import com.undeadliner.secret.approval.NOW
import com.undeadliner.secret.approval.StoredAsk
import com.undeadliner.secret.approval.StoredClient
import com.undeadliner.secret.approval.TERMINAL
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.askJson
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val DAY_MS = 24 * 60 * 60_000L

class TerminalLookTest {
    private val keys = MemoryKeys()
    private val file = InMemory()
    private val memories = TerminalMemories(file)
    private val computer = FakeComputer()

    private suspend fun renew(vararg confirmed: StoredClient) = renewKeys(memories, keys, Vectors.vaultKey(), Vectors.vaultId, confirmed.toList())
    private fun look(vararg asks: StoredAsk, client: StoredClient = computer.stored()) = lookOf(listOf(client), asks.toList(), file.memory, keys, Vectors.vaultId, NOW)

    @Test
    fun `after the vault was open once, the request opens without it (AP-9_5)`() = runTest {
        renew(computer.stored())
        val request = look(computer.asksTerminal()).requests.single()
        assertEquals("Office laptop", request.label)
        assertTrue(request.isConfirmedHere)
    }

    @Test
    fun `before that the computer is known by name only, and that is no error (AP-9_10)`() = runTest {
        assertEquals(TerminalLook(unknown = listOf("Office laptop")), look(computer.asksTerminal()))
    }

    @Test
    fun `a computer that was not let in here has no key, and another name or key makes it another computer (must-haves 6 and 8)`() = runTest {
        renew(computer.stored())
        val stranger = FakeComputer("client-2", "Stranger")
        assertEquals(listOf("Stranger"), lookOf(listOf(stranger.stored()), listOf(stranger.asksTerminal()), file.memory, keys, Vectors.vaultId, NOW).unknown)
        listOf(computer.stored().copy(label = "Bank"), computer.stored().copy(publicKey = "other")).forEach { assertTrue(look(computer.asksTerminal(), client = it).requests.isEmpty()) }
    }

    @Test
    fun `an old, a damaged and an answered request do not reach the page (must-have 11)`() = runTest {
        renew(computer.stored())
        assertTrue(look(computer.asksTerminal(askJson(TERMINAL, NOW - DAY_MS - 1))).run { requests.isEmpty() && unfit.size == 1 })
        assertTrue(look(computer.withLinkKey()).run { requests.isEmpty() && unfit.size == 1 })
        assertEquals("another kind is not for this place", TerminalLook(), look(computer.asks(askJson(TERMINAL))))
        memories.change { it.copy(answered = listOf(Answered("ask-1", NOW, "Office laptop", Deed.Terminal))) }
        assertEquals(TerminalLook(), look(computer.asksTerminal()))
    }

    @Test
    fun `one computer has one request, its latest`() = runTest {
        renew(computer.stored())
        val asks = arrayOf(computer.asksTerminal(askJson(TERMINAL, NOW - 9), "old"), computer.asksTerminal(askJson(TERMINAL, NOW), "new"))
        assertEquals(listOf("new"), look(*asks).requests.map(Waiting.Question::id))
    }

    @Test
    fun `a disconnected computer loses its key (AP-9_11)`() = runTest {
        val other = FakeComputer("client-2", "Second")
        renew(computer.stored(), other.stored())
        val kept = keys.find("client-1")
        renew(computer.stored())
        assertNull(keys.find("client-2"))
        assertTrue("the key that is there stays", kept === keys.find("client-1"))
        forgetKey(memories, keys, "client-1")
        assertEquals(emptyMap<String, Any>(), keys.kept)
        assertEquals(emptyList<KnownComputer>(), file.memory.computers)
    }

    @Test
    fun `after a refusal the phone says nothing about this computer for an hour (must-have 10)`() = runTest {
        val hour = 60 * 60_000L
        val memory = TerminalMemory(refusedAt = mapOf("client-1" to NOW))
        val ask = computer.asksTerminal()
        assertFalse(isWorthTelling(listOf(ask), memory, NOW + hour - 1))
        assertTrue(isWorthTelling(listOf(ask), memory, NOW + hour))
        assertTrue("a clock set back", isWorthTelling(listOf(ask), memory, NOW - 1))
        assertTrue("another computer", isWorthTelling(listOf(ask, FakeComputer("client-2").asksTerminal(requestId = "ask-2")), memory, NOW))
        assertFalse(isWorthTelling(listOf(computer.asks(askJson(TERMINAL))), TerminalMemory(), NOW))
    }
}
