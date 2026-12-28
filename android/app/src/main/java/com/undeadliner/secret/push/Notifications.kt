package com.undeadliner.secret.push

import android.content.Context
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.unifiedpush.android.connector.UnifiedPush

private const val INSTANCE = "vault"
private const val PUSH_ID_BYTES = 12

enum class PushStatus {
    /** Nothing is known yet. */
    Working,
    On,

    /** The phone has no Google Play services, which carry the notifications. */
    NoPlayServices,

    /** The server sends no notifications. */
    NoServerKey,
    Failed,
}

/** The name of this phone at the server's notifications; made once and kept. */
interface PushIdStore {
    suspend fun get(): String?
    suspend fun set(pushId: String?)
}

/**
 * The address the server's notifications go to. Only the distributor inside this application is used: it registers at
 * Google Play services with the server's own key, so that no other service sees the messages and no other application is
 * asked. It is never registered without that key, because then the library would go through a gateway of its authors.
 */
class Notifications(private val context: Context, private val server: PushServer, private val ids: PushIdStore) {
    private val current = MutableStateFlow(PushStatus.Working)

    val status: StateFlow<PushStatus> = current.asStateFlow()

    suspend fun turnOn(): Unit = carefully {
        val key = server.publicKey()
        val embedded = context.packageName
        when {
            key == null -> current.value = PushStatus.NoServerKey
            embedded !in UnifiedPush.getDistributors(context) -> current.value = PushStatus.NoPlayServices
            else -> {
                UnifiedPush.saveDistributor(context, embedded)
                UnifiedPush.register(context, INSTANCE, null, key)
            }
        }
    }

    /** Called by the library, also when Google has changed the address. */
    suspend fun addressed(endpoint: String, p256dh: String, auth: String): Unit = carefully {
        server.subscribe(Subscription(pushId(), endpoint, p256dh, auth))
        current.value = PushStatus.On
    }

    fun failed() {
        current.value = PushStatus.Failed
    }

    /** The phone leaves the vault. An address that stays at the server only brings a notification without content. */
    suspend fun turnOff() {
        ids.get()?.let { pushId -> carefully { server.unsubscribe(pushId) } }
        ids.set(null)
        UnifiedPush.unregister(context, INSTANCE)
        current.value = PushStatus.Working
    }

    private suspend fun pushId(): String = ids.get() ?: toBase64url(randomBytes(PUSH_ID_BYTES)).also { ids.set(it) }

    /** Notifications are a comfort: their trouble shows in the settings and nowhere else. */
    private suspend fun carefully(work: suspend () -> Unit): Unit = try {
        work()
    } catch (_: IOException) {
        failed()
    } catch (_: UnifiedPush.VapidNotValidException) {
        failed()
    }
}
