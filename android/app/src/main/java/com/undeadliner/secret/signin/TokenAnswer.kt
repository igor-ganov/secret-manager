package com.undeadliner.secret.signin

import com.undeadliner.secret.crypto.fromBase64url
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

private const val CLOCK_TOLERANCE_SECONDS = 30
private const val DEFAULT_LIFETIME_SECONDS = 300L

@Serializable
data class TokenAnswer(
    @SerialName("access_token") val accessToken: String,
    @SerialName("token_type") val tokenType: String,
    @SerialName("expires_in") val expiresIn: Long = DEFAULT_LIFETIME_SECONDS,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("id_token") val idToken: String? = null,
)

/** `null` for a refusal and for anything that is not a token answer. */
fun tokenAnswerOf(answer: HttpAnswer): TokenAnswer? = try {
    answers.decodeFromString<TokenAnswer>(answer.body)
        .takeIf { answer.status == 200 && it.accessToken.isNotEmpty() && it.tokenType.equals("bearer", ignoreCase = true) }
} catch (_: SerializationException) {
    null
}

private fun jsonOf(part: String): JsonObject? = try {
    fromBase64url(part)?.let { answers.parseToJsonElement(it.decodeToString()) as? JsonObject }
} catch (_: SerializationException) {
    null
}

private fun JsonObject.textOf(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content

private fun JsonObject.secondsOf(name: String): Long? =
    (get(name) as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull

private fun names(audience: JsonElement?, clientId: String): Boolean = when (audience) {
    is JsonArray -> audience.any { names(it, clientId) }
    is JsonPrimitive -> audience.isString && audience.content == clientId
    else -> false
}

/**
 * Whether the ID token was issued by [config]'s issuer to this application, for the sign-in with this [nonce]. The signature
 * is not checked, as in the TypeScript: the token came straight from the issuer over TLS (OpenID Connect Core, 3.1.3.7).
 */
fun isIdTokenFor(config: SsoConfig, idToken: String, nonce: String?, nowMs: Long): Boolean {
    val parts = idToken.split(".")
    val header = parts.takeIf { it.size == 3 }?.let { jsonOf(it[0]) } ?: return false
    val claims = jsonOf(parts[1]) ?: return false
    val now = nowMs / 1000
    return header.textOf("alg") == "ES256" && "crit" !in header &&
        claims.textOf("iss") == config.issuer &&
        names(claims["aud"], config.clientId) &&
        claims.textOf("azp").let { it == null || it == config.clientId } &&
        !claims.textOf("sub").isNullOrEmpty() &&
        claims.secondsOf("iat") != null &&
        claims.secondsOf("exp").let { it != null && it > now - CLOCK_TOLERANCE_SECONDS } &&
        (nonce == null || claims.textOf("nonce") == nonce)
}
