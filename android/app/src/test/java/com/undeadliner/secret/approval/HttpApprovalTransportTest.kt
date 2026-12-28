package com.undeadliner.secret.approval

import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.app.noticeOf
import com.undeadliner.secret.push.HttpPushServer
import com.undeadliner.secret.push.Subscription
import com.undeadliner.secret.signin.Http
import com.undeadliner.secret.signin.HttpAnswer
import com.undeadliner.secret.signin.HttpRequest
import com.undeadliner.secret.vault.VaultHttp
import com.undeadliner.secret.vault.VaultHttpError
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shapes of specs/vault-approval/design.md §4. */
class HttpApprovalTransportTest {
    private val sent = mutableListOf<HttpRequest>()

    private fun answering(status: Int, body: String = ""): VaultHttp {
        val http: Http = { request -> HttpAnswer(status, body).also { sent += request } }
        return VaultHttp("https://secret.test/api/vault", http) { "at" }
    }

    private fun last(): String = sent.last().run { "$method ${url.removePrefix("https://secret.test/api/vault")} ${body.orEmpty()}" }

    @Test
    fun `reads computers and requests`() = runTest {
        val more = """"commit":"CC","phoneKey":"","phoneNonce":"","nonce":"NN","createdAt":5,"seenAt":8"""
        val clients = """{"now":9,"clients":[{"clientId":"c","label":"PC","publicKey":"BA",$more,"connectedAt":0},{"clientId":"d","label":"PC 2","publicKey":"BA",$more,"connectedAt":6}]}"""
        val read = HttpApprovalTransport(answering(200, clients)).clients()
        assertEquals(9L, read.now)
        assertEquals(StoredClient("c", "PC", "BA", 5, 0, commit = "CC", nonce = "NN", seenAt = 8), read.clients.first())
        assertEquals(listOf(false, true), read.clients.map(StoredClient::isConnected))
        assertEquals("GET /clients ", last())
        assertEquals(listOf(StoredAsk("r", "c", "AA", 7)), HttpApprovalTransport(answering(200, """{"asks":[{"requestId":"r","clientId":"c","ask":"AA","createdAt":7}]}""")).asks())
        assertEquals("GET /asks ", last())
        assertThrows(VaultHttpError::class.java) { runBlocking { HttpApprovalTransport(answering(200, "<html>")).asks() } }
    }

    @Test
    fun `sends links, answers and removals`() = runTest {
        val server = HttpApprovalTransport(answering(204))
        assertTrue(server.link("c", "AA"))
        assertEquals("""PUT /clients/c/link {"wrapped":"AA"}""", last())
        assertTrue(server.meet("c", "KK", "NN"))
        assertEquals("""PUT /clients/c/meeting {"phoneKey":"KK","phoneNonce":"NN"}""", last())
        assertTrue(server.answer("r", "AA"))
        assertEquals("""PUT /asks/r/answer {"answer":"AA"}""", last())
        assertTrue(server.disconnect("c"))
        assertEquals("DELETE /clients/c ", last())
        assertTrue(server.removeKey("k"))
        assertEquals("DELETE /keys/k ", last())
    }

    @Test
    fun `an ended request is an answer, other statuses are errors`() = runTest {
        listOf(404, 409).forEach { assertFalse(HttpApprovalTransport(answering(it)).answer("r", "AA")) }
        assertThrows(VaultHttpError::class.java) { runBlocking { HttpApprovalTransport(answering(500)).answer("r", "AA") } }
    }

    @Test
    fun `a name in use and a full server are told apart`() = runTest {
        fun why(status: Int, work: suspend ApprovalTransport.() -> Boolean): Notice? =
            assertThrows(IOException::class.java) { runBlocking { check(HttpApprovalTransport(answering(status)).work()) } }.let(::noticeOf)
        assertEquals(Notice.NameInUse, why(422) { link("c", "AA") })
        assertEquals(Notice.TooManyComputers, why(429) { link("c", "AA") })
        assertEquals(Notice.NoRoom, why(429) { answer("r", "AA") })
        assertEquals(Notice.ServerTrouble, why(500) { answer("r", "AA") })
    }

    @Test
    fun `the address for notifications`() = runTest {
        assertEquals("BKey", HttpPushServer(answering(200, """{"publicKey":"BKey"}""")).publicKey())
        assertNull(HttpPushServer(answering(200, "{}")).publicKey())
        HttpPushServer(answering(204)).subscribe(Subscription("p", "https://fcm.googleapis.com/fcm/send/x", "BA", "AA"))
        assertEquals("""PUT /push {"pushId":"p","endpoint":"https://fcm.googleapis.com/fcm/send/x","p256dh":"BA","auth":"AA"}""", last())
        HttpPushServer(answering(204)).unsubscribe("p")
        assertEquals("DELETE /push/p ", last())
    }
}
