package com.undeadliner.secret.push

import org.junit.Assert.assertEquals
import org.junit.Test

class AskKindTest {
    @Test
    fun `one of two words says what waits, and anything else is a request`() {
        assertEquals(AskKind.Computer, askKindOf("connect".encodeToByteArray()))
        listOf("ask", "vault", "", "connect ", "CONNECT").forEach { assertEquals(it, AskKind.Request, askKindOf(it.encodeToByteArray())) }
        assertEquals(AskKind.Request, askKindOf(ByteArray(4000) { -1 }))
    }
}
