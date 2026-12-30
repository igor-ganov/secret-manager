package com.undeadliner.secret.approval

import com.undeadliner.secret.EMPTY
import com.undeadliner.secret.SoftwarePair
import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.ConnectClaim
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.MetLink
import com.undeadliner.secret.crypto.commitOf
import com.undeadliner.secret.crypto.connectCodeOf
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.openAsk
import com.undeadliner.secret.crypto.terminalKeyOf
import com.undeadliner.secret.crypto.transcriptOf
import com.undeadliner.secret.crypto.unwrapMetLink
import com.undeadliner.secret.list
import com.undeadliner.secret.part
import com.undeadliner.secret.text
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.entryOf
import java.security.KeyFactory
import java.security.spec.PKCS8EncodedKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the console seals opens here, byte for byte; the way back is checked by scripts/android/check-seals.ts. */
class ApprovalVectorsTest {
    private val vectors = Vectors.approval
    private val place = LinkPlace(Vectors.vaultId, vectors.text("clientId"), vectors.text("label"))
    private val linkKey = linkKeyOf(Vectors.vaultKey(), place)

    private fun placeOf(message: JsonElement) = AskPlace(Vectors.vaultId, place.clientId, message.jsonObject.text("requestId"))

    @Test
    fun `the link key is the same`() {
        linkKey.use { assertArrayEquals(vectors.bytes("linkKey"), it) }
    }

    @Test
    fun `the key for the terminal is the same`() {
        terminalKeyOf(linkKey).use { assertArrayEquals(vectors.bytes("terminalKey"), it) }
    }

    private val claim = ConnectClaim(place.clientId, place.label, vectors.text("publicKey"))
    private val transcript = transcriptOf(Vectors.vaultId, claim, vectors.text("phoneKey"), vectors.text("phoneNonce"), vectors.text("nonce"))

    @Test
    fun `the promise, the transcript and the code are the same`() {
        assertEquals(vectors.text("commit"), commitOf(claim, vectors.text("nonce")))
        assertArrayEquals(vectors.bytes("transcript"), transcript)
        assertEquals(vectors.text("code"), connectCodeOf(transcript))
        assertEquals("000007", connectCodeOf(byteArrayOf(0, 0, 0, 0, 0, 7, 9)))
        /* Six bytes of 255: 281474976710655. */
        assertEquals("710655", connectCodeOf(ByteArray(32) { -1 }))
    }

    @Test
    fun `a wrapped link opens with the transcript of the meeting only`() {
        val pair = SoftwarePair(vectors.bytes("publicKey"), KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(vectors.bytes("privateKey"))))
        val wrapped = vectors.bytes("wrappedLink")
        val phoneKey = vectors.bytes("phoneKey")
        val met = MetLink(Vectors.vaultId, place.clientId, transcript)
        assertTrue(unwrapMetLink(met, pair, phoneKey, wrapped)?.sameAs(linkKey) == true)
        assertNull(unwrapMetLink(MetLink(Vectors.vaultId, place.clientId, ByteArray(32)), pair, phoneKey, wrapped))
        assertNull(unwrapMetLink(MetLink(Vectors.vaultId, "another", transcript), pair, phoneKey, wrapped))
        assertNull(unwrapMetLink(met, pair, pair.publicKey, wrapped))
    }

    @Test
    fun `asks open and are understood`() {
        val asks = vectors.list("messages").map { message ->
            val sealed = message.jsonObject.part("ask")
            val (key, other) = listOf(linkKey, terminalKeyOf(linkKey)).let { if ("terminal" in sealed.text("json")) it.reversed() else it }
            val opened = checkNotNull(openAsk(key, placeOf(message), sealed.bytes("sealed")))
            assertNull(openAsk(other, placeOf(message), sealed.bytes("sealed")))
            assertEquals(sealed.text("json"), opened.decodeToString())
            assertNull(openAsk(key, placeOf(message).copy(requestId = "other"), sealed.bytes("sealed")))
            checkNotNull(decodeAsk(opened))
        }
        assertEquals(listOf(Action.Read::class, Action.ListNames::class, Action.Save::class, Action.SignIn::class, Action.Terminal::class, Action.MemberLink::class), asks.map { it.action::class })
        assertEquals(setOf("Проверить \"demo\" \\ 🔑"), asks.map(Ask::reason).toSet())
    }

    @Test
    fun `answers are written as the console reads them`() {
        val answers = vectors.list("messages").flatMap { it.jsonObject.list("answers") }.map { Json.parseToJsonElement(it.jsonObject.text("json")).jsonObject }
        answers.forEach { assertEquals(it, Json.parseToJsonElement(encodeAnswer(answerOf(it)).decodeToString())) }
    }

    private fun answerOf(json: JsonObject): Answer = when (json.text("kind")) {
        "refused" -> Answer.Refused
        "read" -> Answer.Read(json.list("items").map { itemOf(it.jsonObject) })
        "saved" -> Answer.Saved(json.text("name"))
        "signed-in" -> Answer.SignedIn(json.text("code"))
        "link-made" -> Answer.LinkMade
        "terminal" -> Answer.Terminal(json.text("account"), json.text("device"), json.text("key"))
        else -> Answer.Names(json.list("items").map { listed -> OpenedEntry("id", 1, checkNotNull(entryOf(JsonObject(listed.jsonObject + ("value" to EMPTY))))) })
    }

    private fun itemOf(json: JsonObject): ReadItem = when {
        "entry" in json -> ReadItem.Given(json.text("asked"), checkNotNull(entryOf(json.part("entry"))))
        "refused" in json -> ReadItem.Refused(json.text("asked"))
        else -> ReadItem.TooLarge(json.text("asked"))
    }
}
