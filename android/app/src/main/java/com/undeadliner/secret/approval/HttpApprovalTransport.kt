package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.CONFLICT
import com.undeadliner.secret.vault.NOT_FOUND
import com.undeadliner.secret.vault.VaultHttp
import com.undeadliner.secret.vault.VaultHttpError
import com.undeadliner.secret.vault.vaultJson
import java.io.IOException
import kotlinx.serialization.Serializable

@Serializable
private data class AskList(val asks: List<StoredAsk>)

@Serializable
private data class Half(val phoneKey: String, val phoneNonce: String)

@Serializable
private data class Link(val wrapped: String)

@Serializable
private data class SealedAnswer(val answer: String)

private val GONE = setOf(CONFLICT, NOT_FOUND)
private const val NAME_IN_USE = 422
private const val NO_ROOM = 429

/** Statuses the owner can do something about become errors with a name. */
private suspend fun naming(reasons: Map<Int, () -> IOException>, work: suspend () -> Boolean): Boolean = try {
    work()
} catch (error: VaultHttpError) {
    throw reasons[error.status]?.invoke() ?: error
}

/** Specs: vault-approval design §4. */
class HttpApprovalTransport(private val http: VaultHttp) : ApprovalTransport {
    override suspend fun clients(): Clients = http.read<Clients>("/clients")

    override suspend fun meet(clientId: String, phoneKey: String, phoneNonce: String): Boolean =
        http.accepted("PUT", "/clients/$clientId/meeting", vaultJson.encodeToString(Half(phoneKey, phoneNonce)), GONE)

    override suspend fun link(clientId: String, wrapped: String): Boolean = naming(mapOf(NAME_IN_USE to ::NameInUse, NO_ROOM to ::TooManyComputers)) {
        http.accepted("PUT", "/clients/$clientId/link", vaultJson.encodeToString(Link(wrapped)), GONE)
    }

    override suspend fun disconnect(clientId: String): Boolean = http.accepted("DELETE", "/clients/$clientId", refusals = GONE)

    override suspend fun asks(): List<StoredAsk> = http.read<AskList>("/asks").asks

    override suspend fun answer(requestId: String, sealed: String): Boolean = naming(mapOf(NO_ROOM to ::NoRoomForAnswer)) {
        http.accepted("PUT", "/asks/$requestId/answer", vaultJson.encodeToString(SealedAnswer(sealed)), GONE)
    }

    override suspend fun removeKey(keyId: String): Boolean = http.accepted("DELETE", "/keys/$keyId", refusals = GONE)
}
