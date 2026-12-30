package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.Ask
import com.undeadliner.secret.approval.NOW
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.rawSignatureOf
import com.undeadliner.secret.text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val ACTION = Action.Terminal("device-1", "a1".repeat(32), "b2".repeat(32), "c3".repeat(32))

class TerminalVisitTest {
    private var time = NOW
    private val signer = SoftwareSigner()
    private val question = Waiting.Question("ask-1", "Office laptop", NOW, "client-1", "sealed", Ask("Terminal", "to look", NOW - 5, ACTION), isConfirmedHere = true)
    private fun visit(of: Waiting.Question = question) = visitTo(of, signer = signer) { time }

    private fun partsOf(address: String): List<ByteArray> = address.substringAfter("#ask=").split(".").map { checkNotNull(fromBase64url(it)) }

    @Test
    fun `the page gets the whole request in the fragment, signed`() {
        val address = visit().address
        assertTrue(address.startsWith("$PAGE#ask="))
        val (body, key, signature) = partsOf(address)
        assertArrayEquals(signer.publicKey, key)
        assertEquals(64, signature.size)
        assertTrue(signer.isFrom(body, signature))
        body.indices.forEach { at -> assertFalse(signer.isFrom(body.copyOf().also { it[at] = (it[at] + 1).toByte() }, signature)) }
        val json = Json.parseToJsonElement(body.decodeToString()).jsonObject
        assertEquals(setOf("v", "computer", "key", "login", "pinned", "askedAt", "client", "name", "origin", "at", "port", "secret"), json.keys)
        assertEquals(listOf("https://dash.example", "Office laptop", "client-1", "40000"), listOf("origin", "name", "client", "port").map(json::text))
    }

    @Test
    fun `a computer without an owner says nothing of one, and a long name is cut between its letters`() {
        val long = question.copy(label = "x".repeat(63) + "\uD83D\uDD11", ask = question.ask.copy(action = ACTION.copy(pinned = null)))
        val json = Json.parseToJsonElement(partsOf(visit(long).address).first().decodeToString()).jsonObject
        assertFalse("pinned" in json)
        assertEquals("x".repeat(63), json.text("name"))
    }

    @Test
    fun `every visit has a value of its own`() {
        fun secretOf(visit: TerminalVisit) = Json.parseToJsonElement(partsOf(visit.address).first().decodeToString()).jsonObject.text("secret")
        val visits = List(2) { TerminalVisit(question, ACTION, PAGE, 40_000, signer, { NOW }) }
        assertEquals(2, visits.map(::secretOf).toSet().size)
    }

    /** Made by the terminal's own page for this visit, so that neither side changes the format alone. */
    private val owner = listOf("state" to STATE, "account" to "account-1", "device" to "device-2", "key" to "d4".repeat(32), "mac" to OWNER_MAC)
    private val refused = listOf("state" to STATE, "refused" to "1", "mac" to REFUSED_MAC)

    @Test
    fun `reads what the page has answered`() {
        assertEquals(PageAnswer.Owner("account-1", "device-2", "d4".repeat(32)), visit().read(owner))
        assertEquals(PageAnswer.Refused, visit().read(refused))
    }

    @Test
    fun `a change of any field, a repeated one and a missing one are no answer (must-have 2)`() {
        owner.indices.forEach { at ->
            val (name, value) = owner[at]
            val other = if (value.first() == 'e') "f" else "e"
            assertNull(name, visit().read(owner.toMutableList().also { it[at] = name to other + value.drop(1) }))
            assertNull("without $name", visit().read(owner - owner[at]))
            assertNull("$name twice", visit().read(owner + owner[at]))
        }
        assertNull(visit().read(owner + ("refused" to "1")))
        assertNull(visit().read(refused.dropLast(1) + ("mac" to OWNER_MAC)))
    }

    @Test
    fun `an answer for another request of the same visit value is none (must-have 2)`() {
        val other = question.copy(ask = question.ask.copy(action = ACTION.copy(key = "a2".repeat(32))))
        assertNull(visit(other).read(owner))
    }

    @Test
    fun `an answer is taken for five minutes`() {
        val visit = visit()
        time = NOW + VISIT_MS - 1
        assertTrue(visit.read(owner) is PageAnswer.Owner)
        listOf(NOW + VISIT_MS, NOW - 1).forEach { at -> time = at; assertNull(visit.read(owner)) }
    }

    @Test
    fun `short numbers of a signature are filled up`() {
        val der = byteArrayOf(0x30, 7, 2, 1, 5, 2, 2, 0, -1)
        assertArrayEquals(ByteArray(31) + 5 + ByteArray(31) + (-1), rawSignatureOf(der))
    }

    private companion object {
        const val STATE = "z8WWhzQc34WQFg6V4AXcfCXhH5r3B2HD1IJOkoSvMJ8"
        const val OWNER_MAC = "aUJgrMBed3lHXVkp5XD_OreWlSK9ytnoMAF9wD2VnA0"
        const val REFUSED_MAC = "UrXzebgeh2vQtuQibPTe-jAqt8DV1LzPVf37EzsWPsk"
    }
}
