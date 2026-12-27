package com.undeadliner.secret.signin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

data class SsoConfig(val issuer: String, val clientId: String, val redirectUri: String, val resource: String)

/** The part of the issuer's discovery document a sign-in needs. */
@Serializable
data class Provider(
    val issuer: String,
    @SerialName("authorization_endpoint") val authorizationEndpoint: String,
    @SerialName("token_endpoint") val tokenEndpoint: String,
    @SerialName("authorization_response_iss_parameter_supported") val answersWithIssuer: Boolean = false,
)

internal val answers: Json = Json { ignoreUnknownKeys = true }

/** An endpoint has to be as safe as the issuer the application was built with. */
private fun isTrusted(provider: Provider, issuer: String): Boolean = provider.issuer == issuer &&
    listOf(provider.authorizationEndpoint, provider.tokenEndpoint).all { it.startsWith("https://") || it.startsWith("$issuer/") }

/** `null` for a document that is not the issuer's. */
suspend fun discover(issuer: String, http: Http): Provider? {
    val answer = http(HttpRequest("GET", "$issuer/.well-known/openid-configuration", mapOf("accept" to "application/json")))
    return try {
        answers.decodeFromString<Provider>(answer.body).takeIf { answer.status == 200 && isTrusted(it, issuer) }
    } catch (_: SerializationException) {
        null
    }
}
