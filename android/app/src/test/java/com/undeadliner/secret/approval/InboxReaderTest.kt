package com.undeadliner.secret.approval

import com.undeadliner.secret.Vectors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxReaderTest {
    private val reader = InboxReader(Vectors.vaultKey(), Vectors.vaultId) { NOW }
    private val computer = FakeComputer()
    private val read = "\"action\":\"read\",\"names\":[\"Demo\"]"

    private fun waiting(vararg asks: StoredAsk, answered: Set<String> = emptySet(), client: StoredClient = computer.stored()): List<Waiting> =
        reader.read(listOf(client), asks.toList(), answered).waiting

    @Test
    fun `opens what a connected computer asks`() {
        val question = waiting(computer.asks(askJson(read))).single() as Waiting.Question
        assertEquals("Office laptop", question.label)
        assertEquals(Ask("Assistant", "deploy the demo", NOW, Action.Read(listOf("Demo"))), question.ask)
    }

    @Test
    fun `a request for the terminal opens with its own key alone, and that key opens nothing else (AP-9_2)`() {
        val question = waiting(computer.asksTerminal()).single() as Waiting.Question
        assertEquals(Action.Terminal("device-1", "a1".repeat(32), "b2".repeat(32)), question.ask.action)
        assertTrue(waiting(computer.withLinkKey()).single() is Waiting.Unreadable)
        assertTrue(waiting(computer.asksTerminal(askJson(read))).single() is Waiting.Unreadable)
        assertTrue(waiting(computer.asks(askJson(TERMINAL))).single() is Waiting.Unreadable)
        assertTrue(waiting(computer.asksTerminal().copy(kind = null)).single() is Waiting.Unreadable)
    }

    @Test
    fun `a request for the terminal of another shape is refused (AP-9_1)`() {
        val good = askJson(TERMINAL)
        assertEquals("c3".repeat(32), (decodeAsk(askJson("$TERMINAL,\"pinned\":\"${"c3".repeat(32)}\"").encodeToByteArray())?.action as Action.Terminal).pinned)
        listOf(good.replace("device-1", "my laptop"), good.replace("a1a1", "A1A1"), good.replace("b2b2b2", "b2"), askJson("$TERMINAL,\"pinned\":\"yes\"")).forEach {
            assertNull(it, decodeAsk(it.encodeToByteArray()))
        }
    }

    @Test
    fun `an ask is taken for a day, and five minutes ahead`() {
        val day = 24 * 60 * 60_000L
        listOf(NOW - day, NOW + 5 * 60_000L).forEach { at -> assertTrue(waiting(computer.asks(askJson(read, at))).single() is Waiting.Question) }
        listOf(NOW - day - 1, NOW + 5 * 60_000L + 1).forEach { at -> assertTrue(waiting(computer.asks(askJson(read, at))).single() is Waiting.Unreadable) }
    }

    @Test
    fun `an answered request does not come back`() {
        assertTrue(waiting(computer.asks(askJson(read)), answered = setOf("ask-1")).isEmpty())
    }

    @Test
    fun `a renamed computer, a moved request and a request of no connected computer are not shown as questions`() {
        val ask = computer.asks(askJson(read))
        assertTrue(waiting(ask, client = computer.stored().copy(label = "Another")).single() is Waiting.Unreadable)
        assertTrue(waiting(ask.copy(requestId = "ask-2")).single() is Waiting.Unreadable)
        assertTrue(waiting(ask.copy(clientId = "stranger")).isEmpty())
        assertTrue(waiting(ask, client = computer.stored(connectedAt = 0)).single() is Waiting.NewComputer)
    }

    @Test
    fun `a request without a reason, without names or of another shape is refused`() {
        listOf(
            askJson(read, reason = ""),
            askJson("\"action\":\"read\",\"names\":[]"),
            askJson("\"action\":\"read\",\"names\":[1]"),
            askJson("\"action\":\"read\",\"names\":[${List(51) { "\"n\"" }.joinToString(",")}]"),
            askJson("\"action\":\"read\",\"names\":[\"${"n".repeat(201)}\"]"),
            askJson(read, reason = "r".repeat(501)),
            askJson(read).replace("Assistant", "p".repeat(101)),
            askJson("\"action\":7"),
            askJson("\"names\":[\"Demo\"]"),
            askJson("\"action\":\"remove\"", reason = ""),
            askJson("\"action\":\"save\",\"entry\":{\"name\":\"x\"}"),
            "[]",
            "{",
        ).forEach { assertNull(it, decodeAsk(it.encodeToByteArray())) }
    }

    /** 0.4.0 called the first request for a member's link damaged or old; what it needed was an update. */
    @Test
    fun `a kind of request this version does not know is told apart from a damaged one`() {
        val later = "\"action\":\"remove\",\"names\":[\"Demo\"]"
        val question = waiting(computer.asks(askJson(later))).single() as? Waiting.Question
        assertEquals(Ask("Assistant", "deploy the demo", NOW, Action.Unknown), question?.ask)
        assertTrue("an old one is old, whatever it asks", waiting(computer.asks(askJson(later, NOW - 25 * 60 * 60_000L))).single() is Waiting.Unreadable)
    }

    @Test
    fun `the longest texts that are allowed are taken`() {
        val names = List(50) { "\"${"n".repeat(200)}\"" }.joinToString(",")
        val ask = askJson("\"action\":\"read\",\"names\":[$names]", reason = "r".repeat(500)).replace("Assistant", "p".repeat(100))
        assertTrue(decodeAsk(ask.encodeToByteArray())?.action is Action.Read)
    }

    @Test
    fun `an entry with fields this version cannot show is not offered for saving`() {
        val entry = """{"name":"x","kind":"password","value":"dg","description":"","group":"","later":"?"}"""
        assertEquals(Action.SaveUnfit("x", listOf("later")), decodeAsk(askJson("\"action\":\"save\",\"entry\":$entry").encodeToByteArray())?.action)
    }

    @Test
    fun `a computer this phone has not let in is told apart`() {
        val clients = listOf(computer.stored(), FakeComputer("client-2", "Stranger").stored())
        fun seen(confirmed: String) = reader.read(clients, emptyList(), emptySet(), setOf(confirmed)).computers.map { it.label to it.isConfirmedHere }
        assertEquals(listOf("Office laptop" to true, "Stranger" to false), seen(confirmationOf(clients[0].claim)))
        assertEquals("kept by 0.2.0, without the key", listOf("Office laptop" to true, "Stranger" to false), seen("client-1"))
        val exchanged = confirmationOf(clients[0].copy(publicKey = clients[1].publicKey).claim)
        assertEquals("another key under the same id", listOf("Office laptop" to false, "Stranger" to false), seen(exchanged))
    }

    @Test
    fun `an entry without a value or with a name that hides something is not offered for saving`() {
        fun action(name: String, value: String): Action? =
            decodeAsk(askJson(""""action":"save","entry":{"name":"$name","kind":"password","value":"$value","description":"","group":""}""").encodeToByteArray())?.action
        assertTrue(action("Bank", "dg") is Action.Save)
        listOf("Bank" to "", "Bank\u200b" to "dg", " " to "dg", "Ba\u3164nk" to "dg").forEach { (name, value) ->
            assertEquals(name, Action.SaveUnfit(name, emptyList()), action(name, value))
        }
    }

    @Test
    fun `a server that shows one row twice does not make two of it`() {
        val ask = computer.asks(askJson(read))
        val fresh = FakeComputer("client-2", "New one").stored(connectedAt = 0)
        assertEquals(2, reader.read(listOf(computer.stored(), computer.stored(), fresh, fresh), listOf(ask, ask), emptySet()).waiting.size)
        assertEquals(1, reader.read(listOf(computer.stored(), computer.stored()), emptyList(), emptySet()).computers.size)
    }

    @Test
    fun `the oldest comes first, new computers among the rest`() {
        val asks = listOf(computer.asks(askJson(read), "late").copy(createdAt = NOW + 9), computer.asks(askJson(read), "early").copy(createdAt = NOW - 9))
        val fresh = FakeComputer("client-2", "New one").stored(connectedAt = 0)
        val inbox = reader.read(listOf(computer.stored(), fresh), asks, emptySet())
        assertEquals(listOf("early", "client-2", "late"), inbox.waiting.map(Waiting::id))
        assertEquals(listOf("Office laptop"), inbox.computers.map(Computer::label))
    }
}
