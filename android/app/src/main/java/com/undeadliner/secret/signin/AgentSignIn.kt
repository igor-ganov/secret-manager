package com.undeadliner.secret.signin

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** The provider's client for programs; its limits are the provider's to keep. */
data class AgentConfig(val issuer: String, val clientId: String, val redirectUri: String)

/** A computer the provider does not know yet: the hash of its own credential, and what the owner calls it. */
data class NewComputer(val hash: String, val name: String)

/** What the owner lets a program have, for [hours]. The [challenge] and the id of the [request] are the program's. */
data class AgentWish(
    val challenge: String,
    val services: List<String>,
    val permissions: List<String>,
    val hours: Int,
    val request: String,
    val newComputer: NewComputer? = null,
)

/** What the sign-in page has answered. */
sealed interface AgentCode {
    /** Works once, and only with the secret of the program that asked. */
    data class Given(val code: String) : AgentCode {
        override fun toString(): String = "Given"
    }

    data object Refused : AgentCode
    data object TimedOut : AgentCode

    /** The owner came back without an answer. */
    data object Closed : AgentCode
    data object NoBrowser : AgentCode
}

private const val TIMEOUT_MS = 5 * 60_000L

/** Lets a program in with the owner's passkey, given in the browser. This phone's own sign-in has no part in it. */
class AgentSignIn(
    private val config: AgentConfig,
    private val http: Http,
    private val page: () -> BrowserPage,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    /** [isClosed] ends when the owner is back in the application without having answered. */
    suspend fun codeFor(wish: AgentWish, openBrowser: suspend (String) -> Boolean, isClosed: suspend () -> Unit): AgentCode {
        val provider = discover(config.issuer, http) ?: return AgentCode.Refused
        return CallbackListener(page()).use { listener ->
            val transaction = SignInTransaction(listener.port)
            val isOpened = openBrowser(agentAuthorizationUrl(provider, config, transaction, wish))
            if (isOpened) answered(listener, isClosed) { codeOf(it, provider, transaction) } else AgentCode.NoBrowser
        }
    }

    private suspend fun answered(listener: CallbackListener, isClosed: suspend () -> Unit, read: (List<Pair<String, String>>) -> String?): AgentCode =
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                val answer = async { listener.answer() }
                val closed = async { isClosed() }
                select {
                    answer.onAwait { fields -> read(fields)?.let(AgentCode::Given) ?: AgentCode.Refused }
                    closed.onAwait { AgentCode.Closed }
                }.also { coroutineContext.cancelChildren() }
            }
        } ?: AgentCode.TimedOut
}

/** The challenge is the program's. The nonce is there because the provider asks for one: no token comes here to compare it with. */
private fun agentAuthorizationUrl(provider: Provider, config: AgentConfig, transaction: SignInTransaction, wish: AgentWish): String =
    withQuery(
        provider.authorizationEndpoint,
        listOf(
            "client_id" to config.clientId,
            "redirect_uri" to config.redirectUri,
            "response_type" to "code",
            "scope" to (listOf("openid") + wish.permissions).joinToString(" "),
            "code_challenge" to wish.challenge,
            "code_challenge_method" to "S256",
            "state" to transaction.state,
            "nonce" to transaction.nonce,
            "hours" to wish.hours.toString(),
            "agent_request" to wish.request,
        ) + wish.newComputer?.let { listOf("machine_hash" to it.hash, "machine_name" to it.name) }.orEmpty() + wish.services.map { "resource" to it },
    )
