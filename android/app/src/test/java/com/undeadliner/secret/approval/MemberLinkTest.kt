package com.undeadliner.secret.approval

import com.undeadliner.secret.signin.HttpAnswer
import com.undeadliner.secret.signin.HttpRequest
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val REQUEST = "AbCdEfGhIjKlMnOpQrSt_-"
private const val ISSUER = "https://sso.test"

/** AP-7: the message names nobody; whose link it is comes from the provider. */
class MemberLinkTest {
    private val sent = mutableListOf<HttpRequest>()
    private var answer = HttpAnswer(200, view())
    private val links = LinkRequests(ISSUER) { request -> sent += request; answer }

    private fun view(more: String = ""): String = """{"computer":"Laptop","member":"Anna","app":"Library","days":7,"expiresAt":1800000000,"canMake":true,"later":1$more}"""

    private fun decoded(fields: String): Action? = decodeAsk(askJson(fields).encodeToByteArray())?.action

    @Test
    fun `the message has the id of the request and nothing the phone would repeat`() {
        assertEquals(Action.MemberLink(REQUEST), decoded(""""action":"member-link","request":"$REQUEST","member":"Somebody else""""))
        listOf("", ""","request":""""", ""","request":"${REQUEST.drop(1)}"""", ""","request":"${REQUEST}a"""", ""","request":"../../../../admin/xx"""").forEach {
            assertNull(it, decoded(""""action":"member-link"$it"""))
        }
        assertEquals("""{"kind":"link-made"}""", encodeAnswer(Answer.LinkMade).decodeToString())
    }

    @Test
    fun `asks the provider by the id, with nothing that would sign it in`() = runTest {
        assertEquals(LinkWish("Laptop", "Anna", "Library", 7, canMake = true), links.look(REQUEST))
        assertEquals(HttpRequest("GET", "$ISSUER/v1/app/link-requests/$REQUEST"), sent.single())
        assertEquals("$ISSUER/link-request?r=$REQUEST", links.pageOf(REQUEST))
    }

    @Test
    fun `a link is made while it is open or was used, and not when it is gone`() = runTest {
        val made = listOf("open", "used", "cancelled", "expired").map { state ->
            answer = HttpAnswer(200, view(""","made":{"at":1700000000,"state":"$state"}"""))
            checkNotNull(links.look(REQUEST)).isMade
        }
        assertEquals(listOf(true, true, false, false), made)
        answer = HttpAnswer(200, view(""","twin":{"joinedAt":1700000000,"email":"a•••@example.test"}"""))
        assertEquals(Twin(1_700_000_000, "a•••@example.test"), links.look(REQUEST)?.twin)
    }

    @Test
    fun `an unknown request is nothing, and trouble is no answer`() {
        answer = HttpAnswer(404, """{"code":"request_not_found"}""")
        runTest { assertNull(links.look(REQUEST)) }
        listOf(HttpAnswer(500, ""), HttpAnswer(429, "{}"), HttpAnswer(302, ""), HttpAnswer(200, "<html>"), HttpAnswer(200, """{"member":"Anna"}""")).forEach { bad ->
            answer = bad
            assertThrows(bad.toString(), IOException::class.java) { runTest { links.look(REQUEST) } }
        }
        assertTrue(sent.isNotEmpty())
    }
}
