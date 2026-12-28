package com.undeadliner.secret.vault

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.part
import com.undeadliner.secret.signin.Http
import com.undeadliner.secret.signin.HttpAnswer
import com.undeadliner.secret.signin.HttpRequest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class HttpVaultTransportTest {
    private val sent = mutableListOf<HttpRequest>()

    private fun answering(status: Int, body: String = "", token: String? = "at"): HttpVaultTransport {
        val http: Http = { request ->
            sent += request
            HttpAnswer(status, body)
        }
        return HttpVaultTransport(VaultHttp("https://secret.test/api/vault", http) { token })
    }

    @Test
    fun `asks with the access token and reads the answer`() = runTest {
        assertEquals(Vectors.remote, answering(200, Vectors.all.part("remote").toString()).load())
        assertEquals("GET https://secret.test/api/vault", sent.single().run { "$method $url" })
        assertEquals("Bearer at", sent.single().headers["authorization"])
        assertNull(answering(404).load())
    }

    @Test
    fun `sends what the API's schema expects`() = runTest {
        val commit = VaultCommit(3, "bTA", listOf(EntryChange.Put("a", 2, "eA"), EntryChange.Remove("b")))
        assertEquals(true, answering(204).commit(commit))
        assertEquals("POST https://secret.test/api/vault/commits", sent.last().run { "$method $url" })
        assertEquals(
            """{"base":3,"manifest":"bTA","changes":[{"kind":"put","entryId":"a","version":2,"body":"eA"},{"kind":"remove","entryId":"b"}]}""",
            sent.last().body,
        )
        assertEquals(false, answering(409).commit(commit))
        assertEquals(true, answering(204).addKey(StoredKey("k", "device", "Phone", "dzE")))
        assertEquals("""{"keyId":"k","kind":"device","label":"Phone","wrapped":"dzE"}""", sent.last().body)
        assertEquals(false, answering(409).removePairing("k"))
        assertEquals("DELETE https://secret.test/api/vault/keys/k", sent.last().run { "$method $url" })
    }

    @Test
    fun `other statuses are errors, and nothing is sent without a sign-in`() {
        assertThrows(VaultHttpError::class.java) { runBlocking { answering(500).load() } }
        assertThrows(VaultHttpError::class.java) { runBlocking { answering(200, "<html>").load() } }
        assertThrows(SignInNeeded::class.java) { runBlocking { answering(401).load() } }
        val before = sent.size
        assertThrows(SignInNeeded::class.java) { runBlocking { answering(200, token = null).load() } }
        assertEquals(before, sent.size)
    }
}
