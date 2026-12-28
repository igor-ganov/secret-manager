package com.undeadliner.secret.approval

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.ConnectRequest
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.LinkWrapping
import com.undeadliner.secret.crypto.connectProofOf
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.sealAnswer
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.wrapLinkKey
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
    val messages = vectors.list("messages").map { message ->
        val requestId = message.jsonObject.text("requestId")
        val ask = message.jsonObject.part("ask")
        val answers = message.jsonObject.list("answers").map { it.jsonObject.text("json") }.map { json ->
            sealed(json, sealAnswer(linkKey, AskPlace(Vectors.vaultId, place.clientId, requestId), ask.bytes("sealed"), json.encodeToByteArray()))
        }
        JsonObject(message.jsonObject + ("answers" to JsonArray(answers)))
    }
    val at = LinkWrapping(Vectors.vaultId, place.clientId, vectors.bytes("connectSecret"))
    val made = mapOf(
        "linkKey" to toBase64url(linkKey.use(ByteArray::copyOf)),
        "proof" to toBase64url(connectProofOf(vectors.bytes("connectSecret"), ConnectRequest(place.clientId, place.label, vectors.text("publicKey")))),
        "wrappedLink" to toBase64url(checkNotNull(wrapLinkKey(at, vectors.bytes("publicKey"), linkKey))),
    )
    return JsonObject(vectors + made.mapValues { JsonPrimitive(it.value) } + ("messages" to JsonArray(messages)))
}
