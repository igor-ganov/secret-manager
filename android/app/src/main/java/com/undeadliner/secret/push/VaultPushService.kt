package com.undeadliner.secret.push

import com.undeadliner.secret.app.SecretApplication
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/** What the library reports. The content of a message is never looked at: it only says that there is something to load. */
class VaultPushService : PushService() {
    private val graph by lazy { (application as SecretApplication).graph }

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        endpoint.pubKeySet?.let { keys -> graph.addressed(endpoint.url, keys.pubKey, keys.auth) }
    }

    override fun onMessage(message: PushMessage, instance: String): Unit = graph.somethingArrived()

    override fun onRegistrationFailed(reason: FailedReason, instance: String): Unit = graph.notifications.failed()

    override fun onUnregistered(instance: String): Unit = graph.notifications.failed()
}
