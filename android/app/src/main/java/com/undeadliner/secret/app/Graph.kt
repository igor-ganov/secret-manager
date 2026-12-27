package com.undeadliner.secret.app

import android.app.Application
import android.content.Context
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
import com.undeadliner.secret.vault.HttpVaultTransport
import com.undeadliner.secret.vault.VaultTransport
import kotlinx.coroutines.MainScope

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
    val transport: VaultTransport = HttpVaultTransport(API, platformHttp, session::accessToken)
}

class SecretApplication : Application() {
    val graph: Graph by lazy { Graph(this) }
}
