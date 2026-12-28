package com.undeadliner.secret.approval

import com.undeadliner.secret.EMPTY
import com.undeadliner.secret.SoftwarePair
import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.LinkWrapping
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.openAsk
import com.undeadliner.secret.crypto.unwrapForDevice
import com.undeadliner.secret.crypto.unwrapLinkKey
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
    fun `the link of a computer is read and its proof is right`() {
        val link = checkNotNull(parseConnectLink(vectors.text("connectLink")))
        assertEquals(place.clientId, link.clientId)
        assertArrayEquals(vectors.bytes("connectSecret"), link.secret)
        val client = StoredClient(place.clientId, place.label, vectors.text("publicKey"), NOW, 0, vectors.text("proof"))
        assertTrue(linkedComputer(link, listOf(client)) is LinkedComputer.Proven)
    }

    @Test
    fun `a wrapped link opens with the secret of the link only`() {
        val pair = SoftwarePair(vectors.bytes("publicKey"), KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(vectors.bytes("privateKey"))))
        val wrapped = vectors.bytes("wrappedLink")
        val secret = vectors.bytes("connectSecret")
        assertTrue(unwrapLinkKey(LinkWrapping(Vectors.vaultId, place.clientId, secret), pair, wrapped)?.sameAs(linkKey) == true)
        assertNull(unwrapLinkKey(LinkWrapping(Vectors.vaultId, place.clientId, ByteArray(32)), pair, wrapped))
        assertNull(unwrapLinkKey(LinkWrapping(Vectors.vaultId, "another", secret), pair, wrapped))
        assertNull(unwrapForDevice(Vectors.vaultId, pair, wrapped))
    }

    @Test
    fun `asks open and are understood`() {
        val asks = vectors.list("messages").map { message ->
            val sealed = message.jsonObject.part("ask")
            val opened = checkNotNull(openAsk(linkKey, placeOf(message), sealed.bytes("sealed")))
            assertEquals(sealed.text("json"), opened.decodeToString())
            assertNull(openAsk(linkKey, placeOf(message).copy(requestId = "other"), sealed.bytes("sealed")))
            checkNotNull(decodeAsk(opened))
        }
        assertEquals(listOf(Action.Read::class, Action.ListNames::class, Action.Save::class), asks.map { it.action::class })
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
        else -> Answer.Names(json.list("items").map { listed -> OpenedEntry("id", 1, checkNotNull(entryOf(JsonObject(listed.jsonObject + ("value" to EMPTY))))) })
    }

    private fun itemOf(json: JsonObject): ReadItem = when {
        "entry" in json -> ReadItem.Given(json.text("asked"), checkNotNull(entryOf(json.part("entry"))))
        "refused" in json -> ReadItem.Refused(json.text("asked"))
        else -> ReadItem.TooLarge(json.text("asked"))
    }
}
