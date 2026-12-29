package com.undeadliner.secret.approval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
private const val REQUEST = "AbCdEfGhIjKlMnOpQrSt_-"
private const val ONE = "https://one.example"

private fun listed(texts: List<String>): String = texts.joinToString(",", "[", "]") { "\"$it\"" }

/** The same cases as in approval-messages.test.ts: both sides take the same asks (AP-6.2). */
class SignInAskTest {
    private val fit = mapOf(
        "action" to "\"sign-in\"", "codeChallenge" to "\"$CHALLENGE\"", "resources" to listed(listOf(ONE)), "permissions" to "[]", "hours" to "24", "request" to "\"$REQUEST\"",
    )

    /** [changes] is JSON; `null` leaves the field out. */
    private fun decoded(vararg changes: Pair<String, String?>): Action? =
        decodeAsk(askJson((fit + changes).filterValues { it != null }.entries.joinToString(",") { (name, value) -> "\"$name\":$value" }).encodeToByteArray())?.action

    private fun withServices(services: List<String>): Action? = decoded("resources" to listed(services))

    @Test
    fun `names the services and carries the challenge, the lifetime and the id`() {
        val services = listOf("https://one.example/api", "https://two.example")
        assertEquals(Action.SignIn(CHALLENGE, services, emptyList(), 24, REQUEST), withServices(services))
        assertEquals(20, (withServices(List(20) { "https://s$it.example" }) as Action.SignIn).services.size)
        assertEquals(Action.SignIn(CHALLENGE, listOf(ONE), emptyList(), 168, REQUEST, CHALLENGE), decoded("hours" to "168", "machine" to "\"$CHALLENGE\""))
    }

    @Test
    fun `a permission may come without a service, and an unknown one can only be refused`() {
        assertEquals(Action.SignIn(CHALLENGE, emptyList(), listOf("members.clients"), 24, REQUEST), decoded("resources" to "[]", "permissions" to listed(listOf("members.clients"))))
        val unfit = decoded("permissions" to listed(listOf("members.clients", "members.invite")))
        assertEquals(Action.SignInUnfit(listOf(ONE), listOf("members.invite")), unfit)
    }

    /** A later version may add a field, and this one goes on working (design §2). */
    @Test
    fun `a field this version does not know changes nothing`() {
        assertEquals(decoded(), decoded("later" to "2"))
        assertTrue(decoded() is Action.SignIn)
    }

    @Test
    fun `an address that is not plainly one service cannot be allowed`() {
        val wrong = listOf(
            "http://one.example", "https://one.example@two.example", "https://one.example:8443", "https://one.example/?next=x", "https://one.example/api?",
            "https://one.example/#x", "https://ONE.example/a", "https://one.example/a/../b", "https://one.example/", "https://\u043Ene.example", "https://one",
            "https://one.example/${"a".repeat(200)}", "https://one.example\\n", "",
        )
        wrong.forEach { assertNull(it, withServices(listOf(it))) }
        wrong.forEach { assertNull(it, withServices(listOf("https://two.example", it))) }
    }

    @Test
    fun `none at all, too many or the same one twice cannot be allowed`() {
        assertNull(withServices(emptyList()))
        assertNull(withServices(List(21) { "https://s$it.example" }))
        assertNull(withServices(listOf(ONE, ONE)))
        listOf(listOf("members.clients", "members.clients"), listOf("Members clients"), ('a'..'k').map(Char::toString)).forEach { assertNull(it.toString(), decoded("permissions" to listed(it))) }
        assertNull(decoded("permissions" to null))
    }

    @Test
    fun `a lifetime is 1 to 168 whole hours`() {
        listOf("0", "169", "0.5", "-1", "\"24\"", null).forEach { assertNull(it, decoded("hours" to it)) }
    }

    @Test
    fun `the challenge, the id and the computer have one form`() {
        listOf("", CHALLENGE.drop(1), CHALLENGE.drop(1) + "=", CHALLENGE + "a").forEach {
            assertNull(it, decoded("codeChallenge" to "\"$it\""))
            assertNull(it, decoded("machine" to "\"$it\""))
        }
        listOf("\"\"", "\"${REQUEST.drop(1)}\"", "\"${REQUEST}a\"", null).forEach { assertNull(it, decoded("request" to it)) }
    }
}
