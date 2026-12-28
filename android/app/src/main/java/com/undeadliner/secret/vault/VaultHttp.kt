package com.undeadliner.secret.vault

import com.undeadliner.secret.signin.Http
import com.undeadliner.secret.signin.HttpAnswer
import com.undeadliner.secret.signin.HttpRequest
import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class VaultHttpError(val status: Int) : IOException("The vault server answered $status.")

class SignInNeeded : IOException("Sign in first.")

/** Signed in as a person this vault is not for. */
class NotTheOwner : IOException("This vault is not for this account.")

const val OK: Int = 200
const val NO_CONTENT: Int = 204
const val NOT_FOUND: Int = 404
const val CONFLICT: Int = 409
private const val UNAUTHORIZED = 401
private const val FORBIDDEN = 403

internal val vaultJson: Json = Json {
    ignoreUnknownKeys = true
    classDiscriminator = "kind"
}

/** Requests to the vault's API. The statuses a caller handles are answers; any other one is an error. */
class VaultHttp(private val url: String, private val http: Http, private val accessToken: suspend () -> String?) {
    suspend fun call(method: String, path: String, expected: Set<Int>, body: String? = null): HttpAnswer {
        val token = accessToken() ?: throw SignInNeeded()
        val headers = mapOf("authorization" to "Bearer $token", "content-type" to "application/json")
        val answer = http(HttpRequest(method, url + path, headers, body))
        return when (answer.status) {
            in expected -> answer
            UNAUTHORIZED -> throw SignInNeeded()
            FORBIDDEN -> throw NotTheOwner()
            else -> throw VaultHttpError(answer.status)
        }
    }

    /** `false` for a conflict, and for the [refusals] that mean the same to the caller. */
    suspend fun accepted(method: String, path: String, body: String? = null, refusals: Set<Int> = setOf(CONFLICT)): Boolean =
        call(method, path, refusals + NO_CONTENT, body).status == NO_CONTENT

    suspend inline fun <reified T> read(path: String): T = call("GET", path, setOf(OK)).decoded()
}

inline fun <reified T> HttpAnswer.decoded(): T = decodedWith { decodeFromString<T>(it) }

fun <T> HttpAnswer.decodedWith(decode: Json.(String) -> T): T = try {
    vaultJson.decode(body)
} catch (_: SerializationException) {
    throw VaultHttpError(status)
}
