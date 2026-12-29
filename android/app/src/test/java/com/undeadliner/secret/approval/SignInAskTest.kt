package com.undeadliner.secret.approval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"

/** The same cases as in approval-messages.test.ts: both sides take the same asks (AP-6.2). */
class SignInAskTest {
    private fun decoded(services: List<String>, challenge: String = CHALLENGE): Action? =
        decodeAsk(askJson(""""action":"sign-in","codeChallenge":"$challenge","resources":[${services.joinToString(",") { "\"$it\"" }}]""").encodeToByteArray())?.action

    @Test
    fun `names the services and carries the challenge`() {
        val services = listOf("https://one.example/api", "https://two.example")
        assertEquals(Action.SignIn(CHALLENGE, services), decoded(services))
        assertEquals(20, (decoded(List(20) { "https://s$it.example" }) as Action.SignIn).services.size)
    }

    /** A later version may add a field, such as how long the access lasts, and this one goes on working (design §2). */
    @Test
    fun `a field this version does not know changes nothing`() {
        val ask = askJson(""""action":"sign-in","codeChallenge":"$CHALLENGE","resources":["https://one.example"],"hours":2""")
        assertEquals(Action.SignIn(CHALLENGE, listOf("https://one.example")), decodeAsk(ask.encodeToByteArray())?.action)
    }

    @Test
    fun `an address that is not plainly one service cannot be allowed`() {
        val wrong = listOf(
            "http://one.example", "https://one.example@two.example", "https://one.example:8443", "https://one.example/?next=x", "https://one.example/api?",
            "https://one.example/#x", "https://ONE.example/a", "https://one.example/a/../b", "https://one.example/", "https://\u043Ene.example", "https://one",
            "https://one.example/${"a".repeat(200)}", "https://one.example\\n", "",
        )
        wrong.forEach { assertNull(it, decoded(listOf(it))) }
        wrong.forEach { assertNull(it, decoded(listOf("https://two.example", it))) }
    }

    @Test
    fun `none, too many or the same service twice cannot be allowed`() {
        assertNull(decoded(emptyList()))
        assertNull(decoded(List(21) { "https://s$it.example" }))
        assertNull(decoded(listOf("https://one.example", "https://one.example")))
    }

    @Test
    fun `a challenge is 43 characters of base64url`() {
        listOf("", CHALLENGE.drop(1), CHALLENGE.drop(1) + "=", CHALLENGE + "a").forEach { assertNull(it, decoded(listOf("https://one.example"), it)) }
    }
}
