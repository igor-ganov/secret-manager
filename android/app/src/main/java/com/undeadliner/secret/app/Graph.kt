package com.undeadliner.secret.app

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.undeadliner.secret.BuildConfig
import com.undeadliner.secret.R
import com.undeadliner.secret.device.AppSettings
import com.undeadliner.secret.device.FrontActivity
import com.undeadliner.secret.device.PhoneFiles
import com.undeadliner.secret.device.SecretClipboard
import com.undeadliner.secret.signin.BrowserPage
import com.undeadliner.secret.signin.SsoConfig
import com.undeadliner.secret.signin.SsoSession
import com.undeadliner.secret.signin.platformHttp
import com.undeadliner.secret.approval.ApprovalTransport
import com.undeadliner.secret.approval.ConnectLink
import com.undeadliner.secret.approval.HttpApprovalTransport
import com.undeadliner.secret.push.AskNotice
import com.undeadliner.secret.push.HttpPushServer
import com.undeadliner.secret.push.Notifications
import com.undeadliner.secret.update.UpdateCheck
import com.undeadliner.secret.vault.HttpVaultTransport
import com.undeadliner.secret.vault.VaultHttp
import com.undeadliner.secret.vault.VaultTransport
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

private const val API = "${BuildConfig.SITE}/api/vault"

private val CONFIG = SsoConfig(
    issuer = BuildConfig.ISSUER,
    clientId = "secret",
    redirectUri = "${BuildConfig.SITE}/auth/console",
    resource = API,
)

/* The address is declared in the manifest and does nothing but open the window. */
private fun pageFor(context: Context): BrowserPage =
    BrowserPage(context.getString(R.string.browser_done), context.getString(R.string.browser_back), "${BuildConfig.APPLICATION_ID}:/back")

/** The parts of the application, put together once. */
class Graph(application: Application) {
    val files: PhoneFiles = PhoneFiles(application, System::currentTimeMillis)
    val front: FrontActivity = FrontActivity(application)
    val settings: AppSettings = AppSettings(application)
    val clipboard: SecretClipboard = SecretClipboard(application, MainScope())
    val session: SsoSession = SsoSession(CONFIG, platformHttp, files.tokens, System::currentTimeMillis, { pageFor(application) })
    private val http: VaultHttp = VaultHttp(API, platformHttp, session::accessToken)
    val transport: VaultTransport = HttpVaultTransport(http)
    val approvals: ApprovalTransport = HttpApprovalTransport(http)
    val notifications: Notifications = Notifications(application, HttpPushServer(http), files.pushIds)
    val notice: AskNotice = AskNotice(application)
    val updates: UpdateCheck = UpdateCheck(BuildConfig.RELEASES, BuildConfig.VERSION_NAME, platformHttp, SystemClock::elapsedRealtime)

    /** Work that no screen waits for. */
    private val scope = MainScope()
    private val arrived = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val followed = MutableStateFlow<ConnectLink?>(null)

    /** The link of a computer the owner has opened. In memory only; it outlives the lock and the sign-in. */
    val connectLink: StateFlow<ConnectLink?> = followed.asStateFlow()

    fun follow(link: ConnectLink?) {
        if (link != null) {
            forgetLink()
            followed.value = link
        }
    }

    fun forgetLink() {
        followed.value?.wipe()
        followed.value = null
    }

    /** The server says that something waits. */
    val arrivals: SharedFlow<Unit> = arrived.asSharedFlow()

    /** An open vault on the screen shows the request itself; otherwise there is the notification. */
    fun somethingArrived() {
        if (!(front.isOnScreen() && arrived.subscriptionCount.value > 0 && arrived.tryEmit(Unit))) {
            notice.show()
        }
    }

    fun addressed(endpoint: String, p256dh: String, auth: String) {
        scope.launch { notifications.addressed(endpoint, p256dh, auth) }
    }
}

class SecretApplication : Application() {
    val graph: Graph by lazy { Graph(this) }
}
