package com.undeadliner.secret.approval

import com.undeadliner.secret.SoftwarePair
import com.undeadliner.secret.Vectors
import com.undeadliner.secret.crypto.ConnectClaim
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.MetLink
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.bindContext
import com.undeadliner.secret.crypto.commitOf
import com.undeadliner.secret.crypto.connectCodeOf
import com.undeadliner.secret.crypto.decryptBytes
import com.undeadliner.secret.crypto.encryptBytes
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.oneTimePair
import com.undeadliner.secret.crypto.pad
import com.undeadliner.secret.crypto.pointOf
import com.undeadliner.secret.crypto.terminalKeyOf
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.transcriptOf
import com.undeadliner.secret.crypto.unpad
import com.undeadliner.secret.crypto.unwrapMetLink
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

    var now: Long = NOW

    /** Every meeting the phone has tried to put, also when the server did not answer. */
    val meetings: MutableList<Pair<String, String>> = mutableListOf()

    override suspend fun clients(): Clients = refusal?.let { throw it } ?: Clients(now, clients.toList())

    override suspend fun meet(clientId: String, phoneKey: String, phoneNonce: String): Boolean {
        meetings += phoneKey to phoneNonce
        refusal?.let { throw it }
        val row = clients.find { it.clientId == clientId && !it.isConnected } ?: return false
        val isSame = row.phoneKey == phoneKey && row.phoneNonce == phoneNonce
        if (row.nonce.isEmpty()) clients.replaceAll { if (it == row) it.copy(phoneKey = phoneKey, phoneNonce = phoneNonce) else it }
        return isSame || row.nonce.isEmpty()
    }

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
    private val nonce = toBase64url(randomBytes(32))
    private val claim = ConnectClaim(clientId, label, toBase64url(pair.publicKey))
    private val linkKey = linkKeyOf(Vectors.vaultKey(), LinkPlace(Vectors.vaultId, clientId, label))

    fun stored(connectedAt: Long = NOW): StoredClient =
        StoredClient(clientId, label, claim.publicKey, NOW, connectedAt, commit = commitOf(claim, nonce), seenAt = NOW)

    fun putsNonce(row: StoredClient): StoredClient = if (row.phoneKey.isEmpty()) row else row.copy(nonce = nonce)

    private fun transcriptOf(row: StoredClient) = transcriptOf(Vectors.vaultId, claim, row.phoneKey, row.phoneNonce, nonce)

    fun codeFor(row: StoredClient): String = connectCodeOf(transcriptOf(row))

    private val terminalKey = terminalKeyOf(linkKey)

    fun asks(json: String, requestId: String = "ask-1"): StoredAsk = sealed(linkKey, json, requestId, null)

    /** The same with the key for the terminal, and the kind that the server is told. */
    fun asksTerminal(json: String = askJson(TERMINAL), requestId: String = "ask-1", key: VaultKey = terminalKey): StoredAsk = sealed(key, json, requestId, "terminal")

    fun withLinkKey(json: String = askJson(TERMINAL)): StoredAsk = asksTerminal(json, key = linkKey)

    private fun sealed(key: VaultKey, json: String, requestId: String, kind: String?): StoredAsk {
        val context = bindContext("vault/ask/v1", Vectors.vaultId, clientId, requestId)
        return StoredAsk(requestId, clientId, toBase64url(encryptBytes(key, context, pad(json.encodeToByteArray()))), NOW, kind)
    }

    /** `null` when the answer is not one to exactly this ask. */
    fun opens(ask: StoredAsk, answer: String?): JsonObject? {
        val hash = toBase64url(MessageDigest.getInstance("SHA-256").digest(checkNotNull(fromBase64url(ask.ask))))
        val context = bindContext("vault/answer/v1", Vectors.vaultId, clientId, ask.requestId, hash)
        return answer?.let(::fromBase64url)?.let { decryptBytes(if (ask.isTerminal) terminalKey else linkKey, context, it) }?.let(::unpad)
            ?.let { Json.parseToJsonElement(it.decodeToString()).jsonObject }
    }

    fun receives(wrapped: String?, row: StoredClient): VaultKey? = wrapped?.let(::fromBase64url)
        ?.let { unwrapMetLink(MetLink(Vectors.vaultId, clientId, transcriptOf(row)), pair, checkNotNull(fromBase64url(row.phoneKey)), it) }

    fun holds(key: VaultKey?): Boolean = key?.sameAs(linkKey) == true
}

val TERMINAL: String = """"action":"terminal","computer":"device-1","key":"${"a1".repeat(32)}","login":"${"b2".repeat(32)}""""

fun askJson(action: String, askedAt: Long = NOW, reason: String = "deploy the demo"): String =
    """{"program":"Assistant","reason":"$reason","askedAt":$askedAt,$action}"""
