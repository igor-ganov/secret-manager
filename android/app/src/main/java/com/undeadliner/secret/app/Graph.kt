package com.undeadliner.secret.app

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.undeadliner.secret.BuildConfig
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.ApprovalTransport
import com.undeadliner.secret.approval.HttpApprovalTransport
import com.undeadliner.secret.approval.LinkRequests
import com.undeadliner.secret.approval.Meetings
import com.undeadliner.secret.device.AppSettings
import com.undeadliner.secret.device.FrontActivity
import com.undeadliner.secret.device.PhoneFiles
import com.undeadliner.secret.device.SecretClipboard
import com.undeadliner.secret.push.AskKind
import com.undeadliner.secret.push.AskNotice
import com.undeadliner.secret.push.HttpPushServer
import com.undeadliner.secret.push.Notifications
import com.undeadliner.secret.signin.AgentConfig
import com.undeadliner.secret.signin.AgentSignIn
import com.undeadliner.secret.signin.BrowserPage
import com.undeadliner.secret.signin.fieldsOf
import com.undeadliner.secret.signin.SsoConfig
import com.undeadliner.secret.signin.SsoSession
import com.undeadliner.secret.signin.platformHttp
import com.undeadliner.secret.terminal.Fields
import com.undeadliner.secret.terminal.TerminalMemories
import com.undeadliner.secret.terminal.isWorthTelling
import com.undeadliner.secret.update.UpdateCheck
import com.undeadliner.secret.vault.HttpVaultTransport
import com.undeadliner.secret.vault.VaultHttp
import com.undeadliner.secret.vault.VaultTransport
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableSharedFlow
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

private val AGENT = AgentConfig(CONFIG.issuer, BuildConfig.AGENT_CLIENT_ID, CONFIG.redirectUri)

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
    val agentSignIn: AgentSignIn = AgentSignIn(AGENT, platformHttp, { pageFor(application) })
    val links: LinkRequests = LinkRequests(BuildConfig.ISSUER, platformHttp)
    private val http: VaultHttp = VaultHttp(API, platformHttp, session::accessToken)
    val transport: VaultTransport = HttpVaultTransport(http)
    val approvals: ApprovalTransport = HttpApprovalTransport(http)
    val notifications: Notifications = Notifications(application, HttpPushServer(http), files.pushIds)
    val notice: AskNotice = AskNotice(application)
    val terminals: TerminalMemories = TerminalMemories(files.terminal)
    private val terminalBack = MutableSharedFlow<Fields>(extraBufferCapacity = 1)
    val terminalPage: TerminalPage = TerminalPage(front, terminalBack, {
        BrowserPage(application.getString(R.string.terminal_page_done), application.getString(R.string.browser_back), "${BuildConfig.APPLICATION_ID}:/back")
    })
    val updates: UpdateCheck = UpdateCheck(BuildConfig.RELEASES, BuildConfig.VERSION_NAME, platformHttp, SystemClock::elapsedRealtime)

    /** Work that no screen waits for. */
    private val scope = MainScope()
    private val arrived = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val meetings: Meetings = Meetings(files.openings)

    /** The server says that something waits. */
    val arrivals: SharedFlow<Unit> = arrived.asSharedFlow()

    /** An open vault on the screen shows the request itself; otherwise there is the notification. */
    fun somethingArrived(kind: AskKind) {
        if (kind == AskKind.Terminal) scope.launch { if (isTerminalDue()) announce(kind) } else announce(kind)
    }

    /** The word does not say which computer it is, so the phone looks only when it has to be silent about one (AP-9.9). */
    private suspend fun isTerminalDue(): Boolean {
        val memory = terminals.get()
        val now = System.currentTimeMillis()
        val isAnyQuiet = memory.refusedAt.keys.any { memory.isQuiet(it, now) }
        return !isAnyQuiet || when (val asks = attempt { approvals.asks() }) {
            is Attempt.Done -> isWorthTelling(asks.value, memory, now)
            is Attempt.Failed -> memory.computers.any { !memory.isQuiet(it.clientId, now) }
        }
    }

    /** The other way back from the terminal's page, by the address of this application. Whatever comes has to know the open visit. */
    fun returned(address: Uri) {
        address.encodedQuery?.let(::fieldsOf)?.takeIf { it.isNotEmpty() }?.let(terminalBack::tryEmit)
    }

    private fun announce(kind: AskKind) {
        if (!(front.isOnScreen() && arrived.subscriptionCount.value > 0 && arrived.tryEmit(Unit))) {
            notice.show(kind)
        }
    }

    fun addressed(endpoint: String, p256dh: String, auth: String) {
        scope.launch { notifications.addressed(endpoint, p256dh, auth) }
    }
}

class SecretApplication : Application() {
    val graph: Graph by lazy { Graph(this) }
}
