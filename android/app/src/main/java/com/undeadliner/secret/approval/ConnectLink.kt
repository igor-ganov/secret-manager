package com.undeadliner.secret.approval

import com.undeadliner.secret.crypto.ConnectRequest
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.isProofOf

private const val SECRET_BYTES = 32
private const val START = "https://secret.undeadliner.com/connect#"
private const val ID = """[\w-]"""
private val LINK = Regex("""v1\.($ID{1,64})\.($ID{43})""")

/** The link on the screen of a computer. The secret is kept in memory only and never printed. */
class ConnectLink(val clientId: String, val secret: ByteArray) {
    fun wipe(): Unit = secret.fill(0)
}

/** `null` for any other text. */
fun parseConnectLink(text: String): ConnectLink? = text.trim()
    .takeIf { it.startsWith(START) }
    ?.let { LINK.matchEntire(it.removePrefix(START)) }
    ?.destructured
    ?.let { (clientId, secret) -> fromBase64url(secret)?.takeIf { it.size == SECRET_BYTES }?.let { ConnectLink(clientId, it) } }

/** A computer whose name and key are the ones its own link vouches for; there is no other way to make one. */
class ProvenComputer private constructor(val client: StoredClient, internal val secret: ByteArray) {
    companion object {
        /** `null` when somebody on the way has changed the name or the key. */
        fun of(link: ConnectLink, client: StoredClient): ProvenComputer? {
            val request = ConnectRequest(client.clientId, client.label, client.publicKey)
            val isProven = client.clientId == link.clientId && fromBase64url(client.proof)?.let { isProofOf(link.secret, request, it) } == true
            return if (isProven) ProvenComputer(client, link.secret.copyOf()) else null
        }
    }
}

/** What the server shows for a link. */
sealed interface LinkedComputer {
    class Proven(val computer: ProvenComputer) : LinkedComputer

    /** The proof is wrong: the computer must not be connected. */
    data object NotProven : LinkedComputer

    /** The computer waits no longer, or is connected already. */
    data object Gone : LinkedComputer
}

fun linkedComputer(link: ConnectLink, clients: List<StoredClient>): LinkedComputer =
    when (val client = clients.find { it.clientId == link.clientId && !it.isConnected }) {
        null -> LinkedComputer.Gone
        else -> ProvenComputer.of(link, client)?.let(LinkedComputer::Proven) ?: LinkedComputer.NotProven
    }
