package com.undeadliner.secret.signin

import java.net.ConnectException
import java.net.InetAddress
import java.net.Socket
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CallbackListenerTest {
    private fun ask(port: Int, text: String): String = Socket("127.0.0.1", port).use {
        it.soTimeout = 5_000
        it.getOutputStream().write(text.encodeToByteArray())
        it.getInputStream().readBytes().decodeToString()
    }

    private fun get(port: Int, path: String): String = ask(port, "GET $path HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")

    @Test
    fun `answers one callback and ignores everything else`() = runBlocking {
        CallbackListener(BrowserPage("Done", "Back to the application", "test:/back")).use { listener ->
            assertTrue(listener.port in 1024..65535)
            val silent = Socket("127.0.0.1", listener.port)
            assertTrue(get(listener.port, "/favicon.ico").startsWith("HTTP/1.1 404"))
            assertTrue(get(listener.port, "/callback").startsWith("HTTP/1.1 404"))
            assertTrue(ask(listener.port, "POST /callback?state=1 HTTP/1.1\r\n\r\n").startsWith("HTTP/1.1 404"))
            assertTrue(ask(listener.port, "nonsense\r\n\r\n").startsWith("HTTP/1.1 404"))
            val page = get(listener.port, "/callback?code=a%20b&state=1.x&state=2")
            assertTrue(page.startsWith("HTTP/1.1 200") && page.contains("""<a href="test:/back">Back to the application</a>"""))
            assertTrue(page.contains("cache-control: no-store"))
            assertEquals(listOf("code" to "a b", "state" to "1.x", "state" to "2"), withTimeout(1_000) { listener.answer() })
            silent.close()
        }
    }

    @Test
    fun `what is not accepted does not use up the one answer`() = runBlocking {
        CallbackListener(BrowserPage("", "", ""), { it.contains("mac" to "right") }).use { listener ->
            assertTrue(get(listener.port, "/callback?state=1&mac=wrong").startsWith("HTTP/1.1 404"))
            assertTrue(get(listener.port, "/callback?state=1&mac=right").startsWith("HTTP/1.1 200"))
            assertEquals(listOf("state" to "1", "mac" to "right"), withTimeout(1_000) { listener.answer() })
        }
    }

    @Test
    fun `stops listening when closed`() = repeat(50) {
        val listener = CallbackListener(BrowserPage("", "", "")).apply(CallbackListener::close)
        assertThrows(ConnectException::class.java) { Socket(InetAddress.getByName("127.0.0.1"), listener.port) }
    }
}
