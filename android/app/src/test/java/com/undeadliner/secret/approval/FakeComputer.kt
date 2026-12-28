package com.undeadliner.secret.approval

import com.undeadliner.secret.SoftwarePair
import com.undeadliner.secret.Vectors
import com.undeadliner.secret.crypto.ConnectRequest
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.LinkWrapping
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.bindContext
import com.undeadliner.secret.crypto.connectProofOf
import com.undeadliner.secret.crypto.decryptBytes
import com.undeadliner.secret.crypto.encryptBytes
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.oneTimePair
import com.undeadliner.secret.crypto.pad
import com.undeadliner.secret.crypto.pointOf
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.unpad
import com.undeadliner.secret.crypto.unwrapLinkKey
import java.io.IOException
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

const val NOW: Long = 1_798_452_000_000

/** The server for tests: keeps what it is given, once. */
class MemoryApprovals : ApprovalTransport {
    val clients: MutableList<StoredClient> = mutableListOf()
    val asks: MutableList<StoredAsk> = mutableListOf()
    val links: MutableMap<String, String> = mutableMapOf()
    val answers: MutableMap<String, String> = mutableMapOf()
    val removedKeys: MutableList<String> = mutableListOf()
    var calls: Int = 0
    var isLosingReplies: Boolean = false
    var refusal: IOException? = null

    override suspend fun clients(): List<StoredClient> = clients

    override suspend fun link(clientId: String, wrapped: String): Boolean = taken(clientId !in links) {
        links[clientId] = wrapped
        clients.replaceAll { if (it.clientId == clientId) it.copy(connectedAt = NOW) else it }
    }

    override suspend fun disconnect(clientId: String): Boolean =
        taken(clients.any { it.clientId == clientId }) { clients.removeAll { it.clientId == clientId } }

    override suspend fun asks(): List<StoredAsk> = asks

    override suspend fun answer(requestId: String, sealed: String): Boolean = taken(requestId !in answers) { answers[requestId] = sealed }

    override suspend fun removeKey(keyId: String): Boolean = taken(keyId !in removedKeys) { removedKeys += keyId }

    private fun taken(isTaken: Boolean, work: () -> Unit): Boolean {
        calls += 1
        refusal?.let { throw it }
        if (isTaken) work()
        if (isLosingReplies) throw IOException("The connection broke.")
        return isTaken
    }
}

/** What the console does, for a computer the phone has let in. */
class FakeComputer(val clientId: String = "client-1", val label: String = "Office laptop") {
    private val pair = oneTimePair().let { SoftwarePair(pointOf(it.public), it.private) }
    val link = ConnectLink(clientId, ByteArray(32) { 3 })
    private val at = LinkWrapping(Vectors.vaultId, clientId, link.secret)
    private val linkKey = linkKeyOf(Vectors.vaultKey(), LinkPlace(Vectors.vaultId, clientId, label))

    fun stored(connectedAt: Long = NOW): StoredClient = toBase64url(pair.publicKey).let { publicKey ->
        StoredClient(clientId, label, publicKey, NOW, connectedAt, toBase64url(connectProofOf(link.secret, ConnectRequest(clientId, label, publicKey))))
    }

    fun asks(json: String, requestId: String = "ask-1"): StoredAsk {
        val context = bindContext("vault/ask/v1", Vectors.vaultId, clientId, requestId)
        return StoredAsk(requestId, clientId, toBase64url(encryptBytes(linkKey, context, pad(json.encodeToByteArray()))), NOW)
    }

    /** `null` when the answer is not one to exactly this ask. */
    fun opens(ask: StoredAsk, answer: String?): JsonObject? {
        val hash = toBase64url(MessageDigest.getInstance("SHA-256").digest(checkNotNull(fromBase64url(ask.ask))))
        val context = bindContext("vault/answer/v1", Vectors.vaultId, clientId, ask.requestId, hash)
        return answer?.let(::fromBase64url)?.let { decryptBytes(linkKey, context, it) }?.let(::unpad)
            ?.let { Json.parseToJsonElement(it.decodeToString()).jsonObject }
    }

    fun receives(wrapped: String?): VaultKey? =
        wrapped?.let(::fromBase64url)?.let { unwrapLinkKey(at, pair, it) }

    fun holds(key: VaultKey?): Boolean = key?.sameAs(linkKey) == true
}

fun askJson(action: String, askedAt: Long = NOW, reason: String = "deploy the demo"): String =
    """{"program":"Assistant","reason":"$reason","askedAt":$askedAt,$action}"""
