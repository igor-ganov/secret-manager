package com.undeadliner.secret.push

import com.undeadliner.secret.vault.VaultHttp
import com.undeadliner.secret.vault.vaultJson
import kotlinx.serialization.Serializable

/** Where the server sends "there is something to answer". */
@Serializable
data class Subscription(val pushId: String, val endpoint: String, val p256dh: String, val auth: String)

interface PushServer {
    /** The key the server signs its notifications with; `null` while it sends none. */
    suspend fun publicKey(): String?
    suspend fun subscribe(subscription: Subscription)
    suspend fun unsubscribe(pushId: String)
}

@Serializable
private data class ServerKey(val publicKey: String? = null)

/** Specs: vault-approval design §4, §5. */
class HttpPushServer(private val http: VaultHttp) : PushServer {
    override suspend fun publicKey(): String? = http.read<ServerKey>("/push").publicKey?.ifEmpty { null }

    override suspend fun subscribe(subscription: Subscription) {
        http.accepted("PUT", "/push", vaultJson.encodeToString(subscription), emptySet())
    }

    override suspend fun unsubscribe(pushId: String) {
        http.accepted("DELETE", "/push/$pushId", refusals = emptySet())
    }
}
