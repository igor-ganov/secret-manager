package com.undeadliner.secret.approval

import java.io.IOException
import kotlinx.serialization.Serializable

/** A computer that asks to be connected, or is. [connectedAt] is 0 until the phone has given it a link key. */
@Serializable
data class StoredClient(
    val clientId: String,
    val label: String,
    val publicKey: String,
    val createdAt: Long,
    val connectedAt: Long,
    val proof: String = "",
) {
    val isConnected: Boolean get() = connectedAt != 0L
}

/** One open request, sealed as the computer sent it. */
@Serializable
data class StoredAsk(val requestId: String, val clientId: String, val ask: String, val createdAt: Long)

/** Another connected computer has the name of this one. */
class NameInUse : IOException("A connected computer has this name.")

class TooManyComputers : IOException("Too many computers are connected.")

/** The request stays open. */
class NoRoomForAnswer : IOException("The server has no room for this answer now.")

/** The part of the server that carries requests and answers. Trouble on the way is an `IOException`. */
interface ApprovalTransport {
    suspend fun clients(): List<StoredClient>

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
