package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.CONFLICT
import com.undeadliner.secret.vault.NOT_FOUND
import com.undeadliner.secret.vault.VaultHttp
import com.undeadliner.secret.vault.vaultJson
import kotlinx.serialization.Serializable

@Serializable
private data class ClientList(val clients: List<StoredClient>)

@Serializable
private data class AskList(val asks: List<StoredAsk>)

@Serializable
private data class Link(val wrapped: String)

@Serializable
private data class SealedAnswer(val answer: String)

private val GONE = setOf(CONFLICT, NOT_FOUND)

/** Specs: vault-approval design §4. */
class HttpApprovalTransport(private val http: VaultHttp) : ApprovalTransport {
    override suspend fun clients(): List<StoredClient> = http.read<ClientList>("/clients").clients

    override suspend fun link(clientId: String, wrapped: String): Boolean =
        http.accepted("PUT", "/clients/$clientId/link", vaultJson.encodeToString(Link(wrapped)), GONE)

    override suspend fun disconnect(clientId: String): Boolean = http.accepted("DELETE", "/clients/$clientId", refusals = GONE)

    override suspend fun asks(): List<StoredAsk> = http.read<AskList>("/asks").asks

    override suspend fun answer(requestId: String, sealed: String): Boolean =
        http.accepted("PUT", "/asks/$requestId/answer", vaultJson.encodeToString(SealedAnswer(sealed)), GONE)

    override suspend fun removeKey(keyId: String): Boolean = http.accepted("DELETE", "/keys/$keyId", refusals = GONE)
}
