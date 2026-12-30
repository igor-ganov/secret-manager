package com.undeadliner.secret.approval

import com.undeadliner.secret.crypto.ConnectClaim
import java.io.IOException
import kotlinx.serialization.Serializable

/** A computer that asks to be connected, or is. Texts are empty and times 0 until they have come. */
@Serializable
data class StoredClient(
    val clientId: String,
    val label: String,
    val publicKey: String,
    val createdAt: Long,
    val connectedAt: Long,
    val commit: String = "",
    val phoneKey: String = "",
    val phoneNonce: String = "",
    val nonce: String = "",
    val seenAt: Long = 0,
) {
    val isConnected: Boolean get() = connectedAt != 0L
    val claim: ConnectClaim get() = ConnectClaim(clientId, label, publicKey)
}

/** [now] is the clock of the server: only with it can be said how long ago a computer has looked. */
@Serializable
data class Clients(val now: Long = 0, val clients: List<StoredClient>)

/** One open request, sealed as the computer sent it. */
@Serializable
data class StoredAsk(val requestId: String, val clientId: String, val ask: String, val createdAt: Long, val kind: String? = null) {
    /** Sealed with the key that works while the vault is locked. */
    val isTerminal: Boolean get() = kind == "terminal"
}

/** Another connected computer has the name of this one. */
class NameInUse : IOException("A connected computer has this name.")

class TooManyComputers : IOException("Too many computers are connected.")

/** The request stays open. */
class NoRoomForAnswer : IOException("The server has no room for this answer now.")

/** The part of the server that carries requests and answers. Trouble on the way is an `IOException`. */
interface ApprovalTransport {
    suspend fun clients(): Clients

    /** The phone's half of a meeting (design §3). `false` when the computer has met another one, or waits no longer. */
    suspend fun meet(clientId: String, phoneKey: String, phoneNonce: String): Boolean

    /** `false` when the computer waits no longer or has a link already. */
    suspend fun link(clientId: String, wrapped: String): Boolean

    /** `false` when there is no such computer any more. */
    suspend fun disconnect(clientId: String): Boolean

    suspend fun asks(): List<StoredAsk>

    /** `false` when the request is answered already or has ended. */
    suspend fun answer(requestId: String, sealed: String): Boolean

    /** Another device's copy of the vault key. `false` when it is gone already or has to stay. */
    suspend fun removeKey(keyId: String): Boolean
}
