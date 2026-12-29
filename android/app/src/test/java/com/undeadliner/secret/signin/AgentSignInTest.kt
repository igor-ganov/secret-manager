package com.undeadliner.secret.signin

import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
private val SERVICES = listOf("https://one.example/api", "https://two.example")

class AgentSignInTest {
    private val sso = FakeSso()
    private val signIn = AgentSignIn(AgentConfig(CONFIG.issuer, "agent", CONFIG.redirectUri), sso.http, { BrowserPage("", "", "") }, 2_000)

    private fun fieldsOf(url: String): List<Pair<String, String>> = url.substringAfter('?').split("&").map { pair ->
        pair.split("=", limit = 2).map { URLDecoder.decode(it, "UTF-8") }.let { (name, value) -> name to value }
    }

    private suspend fun answer(url: String, change: (Map<String, String>) -> Map<String, String> = { it }) {
        val state = fieldsOf(url).toMap().getValue("state")
        val query = change(mapOf("code" to "ac", "state" to state, "iss" to CONFIG.issuer)).entries.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }
        withContext(Dispatchers.IO) {
            (URI("http://127.0.0.1:${state.substringBefore('.')}/callback?$query").toURL().openConnection() as HttpURLConnection).run { responseCode.also { disconnect() } }
        }
    }

    private fun code(isClosed: suspend () -> Unit = { awaitCancellation() }, openBrowser: suspend (String) -> Boolean): AgentCode =
        runBlocking { signIn.codeFor(CHALLENGE, SERVICES, openBrowser, isClosed) }

    @Test
    fun `asks for exactly these services with the program's challenge, and gives the code on unused`() {
        var url = ""
        assertEquals(AgentCode.Given("ac"), code { url = it; answer(it); true })
        assertTrue(url.startsWith("https://sso.test/authorize?"))
        val asked = fieldsOf(url)
        assertEquals(SERVICES, asked.filter { it.first == "resource" }.map { it.second })
        assertEquals(
            mapOf("client_id" to "agent", "redirect_uri" to CONFIG.redirectUri, "response_type" to "code", "scope" to "openid", "code_challenge" to CHALLENGE, "code_challenge_method" to "S256"),
            asked.toMap() - setOf("state", "nonce", "resource"),
        )
        assertTrue(asked.toMap().getValue("nonce").length >= 43)
        assertEquals("the phone redeems nothing", emptyList<Any>(), sso.forms)
    }

    @Test
    fun `an answer that is not for this sign-in gives no code`() {
        val lies: List<(Map<String, String>) -> Map<String, String>> = listOf(
            { it + ("state" to it.getValue("state") + "x") },
            { it + ("iss" to "https://other.test") },
            { it - "code" },
            { it + ("error" to "access_denied") },
        )
        lies.forEach { lie -> assertEquals(AgentCode.Refused, code { answer(it, lie); true }) }
    }

    @Test
    fun `closed, too slow and without a browser are told apart`() {
        assertEquals(AgentCode.Closed, code(isClosed = {}) { true })
        assertEquals(AgentCode.TimedOut, code { true })
        assertEquals(AgentCode.NoBrowser, code { false })
    }

    @Test
    fun `a provider that names itself otherwise is not opened`() {
        sso.issuer = "https://other.test"
        assertEquals(AgentCode.Refused, code { error("opened") })
    }
}
