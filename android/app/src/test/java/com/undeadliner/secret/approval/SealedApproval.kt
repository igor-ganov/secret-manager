package com.undeadliner.secret.approval

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.ConnectClaim
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.MetLink
import com.undeadliner.secret.crypto.commitOf
import com.undeadliner.secret.crypto.connectCodeOf
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.sealAnswer
import com.undeadliner.secret.crypto.terminalKeyOf
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.transcriptOf
import com.undeadliner.secret.crypto.wrapMetLink
import com.undeadliner.secret.list
import com.undeadliner.secret.part
import com.undeadliner.secret.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

private fun sealed(json: String, body: ByteArray): JsonObject =
    JsonObject(mapOf("json" to JsonPrimitive(json), "sealed" to JsonPrimitive(toBase64url(body))))

/** The same object as `approval` in the vectors, with every key, link and answer made by the Kotlin. */
fun sealedApproval(): JsonObject {
    val vectors = Vectors.approval
    val place = LinkPlace(Vectors.vaultId, vectors.text("clientId"), vectors.text("label"))
    val linkKey = linkKeyOf(Vectors.vaultKey(), place)
    val terminalKey = terminalKeyOf(linkKey)
    val messages = vectors.list("messages").map { message ->
        val requestId = message.jsonObject.text("requestId")
        val ask = message.jsonObject.part("ask")
        val key = if (decodeAsk(ask.text("json").encodeToByteArray())?.action is Action.Terminal) terminalKey else linkKey
        val answers = message.jsonObject.list("answers").map { it.jsonObject.text("json") }.map { json ->
            sealed(json, sealAnswer(key, AskPlace(Vectors.vaultId, place.clientId, requestId), ask.bytes("sealed"), json.encodeToByteArray()))
        }
        JsonObject(message.jsonObject + ("answers" to JsonArray(answers)))
    }
    val claim = ConnectClaim(place.clientId, place.label, vectors.text("publicKey"))
    val own = PhoneMeeting(StoredClient(place.clientId, place.label, claim.publicKey, 0, 0))
    val transcript = transcriptOf(Vectors.vaultId, claim, own.phoneKey, own.phoneNonce, vectors.text("nonce"))
    val made = mapOf(
        "linkKey" to toBase64url(linkKey.use(ByteArray::copyOf)),
        "terminalKey" to toBase64url(terminalKey.use(ByteArray::copyOf)),
        "commit" to commitOf(claim, vectors.text("nonce")),
        "phoneKey" to own.phoneKey,
        "phoneNonce" to own.phoneNonce,
        "transcript" to toBase64url(transcript),
        "code" to connectCodeOf(transcript),
        "wrappedLink" to toBase64url(checkNotNull(wrapMetLink(MetLink(Vectors.vaultId, place.clientId, transcript), own.pair, vectors.bytes("publicKey"), linkKey))),
    )
    return JsonObject(vectors + made.mapValues { JsonPrimitive(it.value) } + ("messages" to JsonArray(messages)))
}
