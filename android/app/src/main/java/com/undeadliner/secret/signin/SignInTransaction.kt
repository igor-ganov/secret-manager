package com.undeadliner.secret.signin

import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import java.security.MessageDigest

private const val RANDOM_BYTES = 32

fun challengeOf(verifier: String): String =
    toBase64url(MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray()))

/** What only this sign-in knows; it stays in memory, and the code is worth nothing without the verifier. */
class SignInTransaction(port: Int) {
    val codeVerifier: String = randomToken()
    val nonce: String = randomToken()

    /** The port tells the page at the redirect address where to hand the answer over. */
    val state: String = "$port.${randomToken()}"

    private fun randomToken(): String = toBase64url(randomBytes(RANDOM_BYTES))
}

fun withQuery(endpoint: String, fields: List<Pair<String, String>>): String = endpoint + (if ('?' in endpoint) "&" else "?") + formOf(fields)

fun authorizationUrl(provider: Provider, config: SsoConfig, transaction: SignInTransaction): String =
    withQuery(
        provider.authorizationEndpoint,
        listOf(
            "client_id" to config.clientId,
            "redirect_uri" to config.redirectUri,
            "response_type" to "code",
            "scope" to "openid",
            "resource" to config.resource,
            "code_challenge" to challengeOf(transaction.codeVerifier),
            "code_challenge_method" to "S256",
            "state" to transaction.state,
            "nonce" to transaction.nonce,
        ),
    )

/** The code, when the answer belongs to this sign-in and to this issuer; `null` otherwise. */
fun codeOf(answer: List<Pair<String, String>>, provider: Provider, transaction: SignInTransaction): String? {
    val fields = answer.groupBy({ it.first }, { it.second })
    val isRepeated = fields.values.any { it.size > 1 }
    val issuer = fields["iss"]?.first()
    val isFromIssuer = if (provider.answersWithIssuer) issuer == provider.issuer else issuer == null || issuer == provider.issuer
    val isOurs = fields["state"]?.first() == transaction.state
    return if (isRepeated || !isOurs || !isFromIssuer || "error" in fields) null else fields["code"]?.first()
}
