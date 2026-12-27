package com.undeadliner.secret.signin

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.part
import com.undeadliner.secret.text
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SsoSessionTest {
    private val tokens = MemoryTokens()
    private var now = NOW

    private fun session(sso: FakeSso, timeoutMs: Long = 5_000): SsoSession =
        SsoSession(CONFIG, sso.http, tokens, { now }, { BrowserPage("", "", "") }, timeoutMs)

    private suspend fun get(url: String): Int = withContext(Dispatchers.IO) {
        (URI(url).toURL().openConnection() as HttpURLConnection).run { responseCode.also { disconnect() } }
    }

    private fun queryOfUrl(url: String): Map<String, String> = queryOf(url.substringAfter('?'))

    /** The browser: takes the address of the sign-in and comes back with the SSO's answer. */
    private fun browser(sso: FakeSso, change: (Map<String, String>) -> Map<String, String> = { it }): suspend (String) -> Unit = { url ->
        val asked = queryOfUrl(url)
        sso.nonce = asked.getValue("nonce")
        val state = asked.getValue("state")
        val answer = change(mapOf("code" to "ac", "state" to state, "iss" to CONFIG.issuer))
        val query = answer.entries.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }
        assertEquals(200, get("http://127.0.0.1:${state.substringBefore('.')}/callback?$query"))
    }

    @Test
    fun `the PKCE challenge is the TypeScript's`() {
        Vectors.all.part("pkce").run { assertEquals(text("challenge"), challengeOf(text("verifier"))) }
    }

    @Test
    fun `signs in with code and PKCE`() = runBlocking {
        val sso = FakeSso()
        var asked = emptyMap<String, String>()
        val outcome = session(sso).signIn { url ->
            asked = queryOfUrl(url)
            assertTrue(url.startsWith("https://sso.test/authorize?"))
            browser(sso)(url)
        }
        assertEquals(SignInOutcome.SignedIn, outcome)
        assertEquals("rt-1", tokens.token)
        assertEquals(
            mapOf("client_id" to "secret", "redirect_uri" to CONFIG.redirectUri, "response_type" to "code", "scope" to "openid", "resource" to CONFIG.resource, "code_challenge_method" to "S256"),
            asked - setOf("state", "nonce", "code_challenge"),
        )
        assertTrue(Regex("""[1-9]\d{3,4}\.[\w-]{43}""").matches(asked.getValue("state")))
        val form = sso.forms.single()
        assertEquals(
            mapOf("grant_type" to "authorization_code", "code" to "ac", "client_id" to "secret", "redirect_uri" to CONFIG.redirectUri, "resource" to CONFIG.resource),
            form - "code_verifier",
        )
        assertEquals(asked["code_challenge"], challengeOf(form.getValue("code_verifier")))
    }

    @Test
    fun `an answer that is not for this sign-in is refused before the code is used`() = runBlocking {
        val lies: List<(Map<String, String>) -> Map<String, String>> = listOf(
            { it + ("state" to it.getValue("state") + "x") },
            { it + ("iss" to "https://other.test") },
            { it - "iss" },
            { it - "code" },
            { it + ("error" to "access_denied") },
        )
        lies.forEachIndexed { index, lie ->
            val sso = FakeSso()
            assertEquals("lie $index", SignInOutcome.Refused, session(sso).signIn(browser(sso, lie)))
            assertEquals("lie $index", emptyList<Any>(), sso.forms)
        }
        assertNull(tokens.token)
    }

    @Test
    fun `an ID token that is not for this sign-in is refused`() = runBlocking {
        val wrong = listOf(
            FakeSso(mapOf("aud" to "\"other\"")),
            FakeSso(mapOf("iss" to "\"https://other.test\"")),
            FakeSso(mapOf("nonce" to "\"other\"")),
            FakeSso(mapOf("exp" to "${NOW / 1000 - 31}")),
            FakeSso(mapOf("sub" to "\"\"")),
            FakeSso(header = """{"alg":"none"}"""),
        )
        wrong.forEachIndexed { index, sso -> assertEquals("token $index", SignInOutcome.Refused, session(sso).signIn(browser(sso))) }
        assertNull(tokens.token)
    }

    @Test
    fun `a discovery document of another issuer is refused`() = runBlocking {
        val sso = FakeSso().apply { issuer = "https://other.test" }
        assertEquals(SignInOutcome.Refused, session(sso).signIn { error("The browser must not open.") })
    }

    @Test
    fun `stops waiting when nobody answers`() = runBlocking {
        assertEquals(SignInOutcome.TimedOut, session(FakeSso(), timeoutMs = 50).signIn {})
    }

    @Test
    fun `requests at the same time present the refresh token once`() = runBlocking {
        val sso = FakeSso()
        session(sso).signIn(browser(sso))
        val fresh = session(sso)
        assertEquals(setOf("at-2"), List(8) { async(Dispatchers.Default) { fresh.accessToken() } }.awaitAll().toSet())
        assertEquals(0, sso.reused)
        assertEquals("rt-2", tokens.token)
    }

    @Test
    fun `renews half a minute before the token ends`() = runBlocking {
        val sso = FakeSso()
        val session = session(sso)
        session.signIn(browser(sso))
        now += 269_000
        assertEquals("at-1", session.accessToken())
        now += 2_000
        assertEquals("at-2", session.accessToken())
    }

    @Test
    fun `without a network the refresh token stays`() = runBlocking {
        val sso = FakeSso().apply { offline = true }
        tokens.token = "rt-0"
        assertThrows(IOException::class.java) { runBlocking { session(sso).accessToken() } }
        assertEquals("rt-0", tokens.token)
    }

    @Test
    fun `a refresh token that got any other answer is never shown again`() = runBlocking {
        listOf(HttpAnswer(400, """{"error":"invalid_grant"}"""), HttpAnswer(502, "<html>"), HttpAnswer(200, "{}")).forEach { answer ->
            val sso = FakeSso().apply { broken = answer }
            tokens.token = "rt-0"
            val session = session(sso)
            assertNull(session.accessToken())
            assertNull(session.accessToken())
            assertEquals(1, sso.forms.size)
            assertNull(tokens.token)
        }
    }
}
