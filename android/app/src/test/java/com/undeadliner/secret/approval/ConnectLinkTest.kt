package com.undeadliner.secret.approval

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectLinkTest {
    private val computer = FakeComputer()
    private val waiting = computer.stored(connectedAt = 0)
    private val secret = "A".repeat(43)
    private val text = "https://secret.undeadliner.com/connect#v1.client-1.$secret"

    @Test
    fun `reads the link and nothing else`() {
        val link = checkNotNull(parseConnectLink(" $text\n"))
        assertEquals("client-1", link.clientId)
        assertArrayEquals(ByteArray(32), link.secret)
        listOf(
            "",
            text.dropLast(1),
            text + "A",
            text.replace("https", "http"),
            text.replace("secret.undeadliner.com", "secret.undeadliner.com.example.test"),
            text.replace("/connect", "/pair"),
            text.replace("#v1", "#v2"),
            text.replace("client-1", ""),
            text.replace("#", "?x#"),
        ).forEach { assertNull(it, parseConnectLink(it)) }
    }

    @Test
    fun `does not print its secret`() {
        assertTrue(secret !in checkNotNull(parseConnectLink(text)).toString())
    }

    @Test
    fun `a computer is proven by its own link only`() {
        assertTrue(linkedComputer(computer.link, listOf(waiting)) is LinkedComputer.Proven)
        val changed = listOf(
            waiting.copy(label = "Another"),
            waiting.copy(publicKey = FakeComputer().stored().publicKey),
            waiting.copy(proof = ""),
            waiting.copy(proof = "%"),
            waiting.copy(proof = waiting.proof.dropLast(4)),
        )
        changed.forEach { assertEquals(LinkedComputer.NotProven, linkedComputer(computer.link, listOf(it))) }
        val other = ConnectLink(computer.clientId, ByteArray(32) { 4 })
        assertEquals(LinkedComputer.NotProven, linkedComputer(other, listOf(waiting)))
    }

    @Test
    fun `a computer that waits no longer is gone`() {
        assertEquals(LinkedComputer.Gone, linkedComputer(computer.link, emptyList()))
        assertEquals(LinkedComputer.Gone, linkedComputer(computer.link, listOf(computer.stored())))
    }
}
