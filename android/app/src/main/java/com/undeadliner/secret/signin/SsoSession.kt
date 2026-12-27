package com.undeadliner.secret.signin

import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class SignInOutcome { SignedIn, Refused, TimedOut }

/** Keeps the refresh token between runs, sealed. */
interface TokenStore {
    suspend fun get(): String?
    suspend fun set(token: String?)
}

private const val LEEWAY_MS = 30_000L
private const val TIMEOUT_MS = 5 * 60_000L

private data class AccessToken(val text: String, val expiresAt: Long)

/** The sign-in at the SSO. [message] is what the browser shows at the end, in case it stays in front. */
class SsoSession(
    private val config: SsoConfig,
    private val http: Http,
    private val tokens: TokenStore,
    private val now: () -> Long,
    private val message: () -> String,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    private val oneAtATime = Mutex()
    private var provider: Provider? = null
    private var access: AccessToken? = null

    suspend fun signIn(openBrowser: suspend (String) -> Unit): SignInOutcome {
        val issuer = provider() ?: return SignInOutcome.Refused
        return CallbackListener(message()).use { listener ->
            val transaction = SignInTransaction(listener.port)
            openBrowser(authorizationUrl(issuer, config, transaction))
            when (val answer = withTimeoutOrNull(timeoutMs) { listener.answer() }) {
                null -> SignInOutcome.TimedOut
                else -> finish(issuer, transaction, answer)
            }
        }
    }

    /** `null`: sign in first. Without a network it is an `IOException`, and the session stays. */
    suspend fun accessToken(): String? = oneAtATime.withLock { usable() ?: tokens.get()?.let { renewed(it) } }

    suspend fun isSignedIn(): Boolean = oneAtATime.withLock { usable() != null || tokens.get() != null }

    suspend fun forget(): Unit = oneAtATime.withLock {
        access = null
        tokens.set(null)
    }

    private fun usable(): String? = access?.takeIf { now() < it.expiresAt - LEEWAY_MS }?.text

    private suspend fun provider(): Provider? = provider ?: discover(config.issuer, http).also { provider = it }

    private suspend fun finish(issuer: Provider, transaction: SignInTransaction, answer: List<Pair<String, String>>): SignInOutcome {
        val code = codeOf(answer, issuer, transaction) ?: return SignInOutcome.Refused
        val asked = mapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to config.redirectUri,
            "code_verifier" to transaction.codeVerifier,
        )
        return oneAtATime.withLock {
            withContext(NonCancellable) {
                val tokens = ask(issuer, asked)?.takeIf { it.idToken != null && isAccepted(it, transaction.nonce) }
                if (tokens == null) SignInOutcome.Refused else SignInOutcome.SignedIn.also { store(tokens) }
            }
        }
    }

    /** A refresh token works once. From the moment it is sent this runs to the end, whoever has stopped waiting for it. */
    private suspend fun renewed(refreshToken: String): String? {
        val issuer = provider() ?: throw IOException("The sign-in service gave an unexpected answer.")
        return withContext(NonCancellable) {
            val answer = ask(issuer, mapOf("grant_type" to "refresh_token", "refresh_token" to refreshToken))
            store(answer?.takeIf { isAccepted(it, nonce = null) })
        }
    }

    private suspend fun ask(issuer: Provider, fields: Map<String, String>): TokenAnswer? {
        val form = formOf(fields + mapOf("client_id" to config.clientId, "resource" to config.resource))
        val headers = mapOf("accept" to "application/json", "content-type" to "application/x-www-form-urlencoded")
        return tokenAnswerOf(http(HttpRequest("POST", issuer.tokenEndpoint, headers, form)))
    }

    private fun isAccepted(answer: TokenAnswer, nonce: String?): Boolean =
        answer.idToken.let { it == null || isIdTokenFor(config, it, nonce, now()) }

    /** The new refresh token is kept before the access token is given out; no usable answer ends the session. */
    private suspend fun store(answer: TokenAnswer?): String? {
        tokens.set(answer?.refreshToken)
        access = answer?.let { AccessToken(it.accessToken, now() + it.expiresIn * 1000) }
        return answer?.accessToken
    }
}
