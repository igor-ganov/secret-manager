package com.undeadliner.secret.terminal

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.approval.Deed
import com.undeadliner.secret.approval.FakeComputer
import com.undeadliner.secret.approval.MemoryApprovals
import com.undeadliner.secret.approval.NOW
import com.undeadliner.secret.approval.TERMINAL
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.askJson
import com.undeadliner.secret.approval.isCurrent
import com.undeadliner.secret.text
import com.undeadliner.secret.vault.KIND_DEVICE
import com.undeadliner.secret.vault.StoredKey
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val PINNED = "\"pinned\":\"c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3\""
private val OLD_PC = StoredKey("key-1", KIND_DEVICE, "Old PC", "wrapped")
private val OWNER = PageAnswer.Owner("account-1", "device-2", "d4".repeat(32))

class TerminalConnectorTest {
    private val server = MemoryApprovals()
    private val file = InMemory()
    private val memories = TerminalMemories(file)
    private val keys = MemoryKeys()
    private val computer = FakeComputer()
    private var holders: List<StoredKey>? = emptyList()
    private var time = NOW
    private var visits = 0
    private var page: suspend () -> Visited = { Visited.Answered(OWNER) }

    private val phone = object : TerminalPhone {
        override suspend fun keyHolders(): List<StoredKey>? = holders
        override suspend fun visit(make: (port: Int) -> TerminalVisit): Visited {
            visits += 1
            assertTrue(make(40_000).address.startsWith(PAGE))
            return page()
        }
    }
    private val connector = TerminalConnector(server, memories, keys, phone, Vectors.vaultId, { time }) { question, _, port -> visitTo(question, port) { time } }

    private suspend fun question(action: String = TERMINAL): Waiting.Question {
        renewKeys(memories, keys, Vectors.vaultKey(), Vectors.vaultId, listOf(computer.stored()))
        val ask = computer.asksTerminal(askJson(action))
        server.asks += ask
        return lookOf(listOf(computer.stored()), listOf(ask), file.memory, keys, Vectors.vaultId, NOW).requests.single()
    }

    @Test
    fun `the owner of the page reaches the computer, sealed for this request, and the history remembers it`() = runTest {
        val question = question()
        assertEquals(TerminalOutcome.Done, connector.connect(question))
        val answer = checkNotNull(computer.opens(server.asks.single(), server.answers["ask-1"]))
        assertEquals(listOf("terminal", "account-1", "device-2", "d4".repeat(32)), listOf("kind", "account", "device", "key").map(answer::text))
        assertEquals(listOf(Deed.Terminal to true), file.memory.answered.map { it.deed to it.isGranted })
        assertEquals("answered, so it does not go to the page again (must-have 11)", TerminalOutcome.Ended, connector.connect(question))
        assertEquals(1, visits)
    }

    @Test
    fun `no on the page is no for the computer, and an hour of silence (must-have 10)`() = runTest {
        page = { Visited.Answered(PageAnswer.Refused) }
        assertEquals(TerminalOutcome.Refused, connector.connect(question()))
        assertEquals("refused", computer.opens(server.asks.single(), server.answers["ask-1"])?.text("kind"))
        assertTrue(file.memory.isQuiet("client-1", NOW))
    }

    @Test
    fun `a page that was closed answers nothing, and the request can be opened again`() = runTest {
        val question = question()
        page = { Visited.Closed }
        assertEquals(TerminalOutcome.NotAnswered(Visited.Closed), connector.connect(question))
        assertTrue(server.answers.isEmpty())
        assertFalse(file.memory.isQuiet("client-1", NOW))
        page = { Visited.Answered(OWNER) }
        assertEquals(TerminalOutcome.Done, connector.connect(question))
    }

    @Test
    fun `an answer that was lost on the way can be given again`() = runTest {
        val question = question()
        server.refusal = IOException("The connection broke.")
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { connector.connect(question) } }
        server.refusal = null
        assertEquals(TerminalOutcome.Done, connector.connect(question))
    }

    @Test
    fun `while another device holds the vault key nothing goes to the page (must-have 7)`() = runTest {
        holders = listOf(OLD_PC)
        val question = question()
        assertEquals(TerminalOutcome.KeyHeld(listOf(OLD_PC)), connector.connect(question))
        assertEquals(0, visits)
        holders = emptyList()
        assertEquals(TerminalOutcome.Done, connector.connect(question))
    }

    @Test
    fun `except for a computer that says it trusts an owner already`() = runTest {
        holders = listOf(OLD_PC)
        assertEquals(TerminalOutcome.Done, connector.connect(question("$TERMINAL,$PINNED")))
    }

    @Test
    fun `what grew old or was taken back while it was on the screen does not reach the page (must-have 11)`() = runTest {
        val question = question()
        time = NOW + 24 * 60 * 60_000L + 1
        assertFalse(question.ask.isCurrent(time))
        assertEquals(TerminalOutcome.Ended, connector.connect(question))
        time = NOW
        server.asks.clear()
        assertEquals(TerminalOutcome.Ended, connector.connect(question))
        assertEquals(0, visits)
    }

    @Test
    fun `an open request of a computer that was not let in on this phone does not reach the page (must-have 6)`() = runTest {
        val question = question()
        assertEquals(TerminalOutcome.Ended, connector.connect(question.copy(isConfirmedHere = false)))
        assertEquals(0, visits)
        assertEquals("the same request is open", TerminalOutcome.Done, connector.connect(question))
    }

    @Test
    fun `without a vault at the server nobody can say who holds its key, so nothing goes to the page (must-have 7)`() = runTest {
        holders = null
        assertEquals(TerminalOutcome.NoVault, connector.connect(question()))
        assertEquals("a pinned one too", TerminalOutcome.NoVault, connector.connect(question("$TERMINAL,$PINNED")))
        assertEquals(0, visits)
        assertTrue(server.answers.isEmpty())
    }
}
