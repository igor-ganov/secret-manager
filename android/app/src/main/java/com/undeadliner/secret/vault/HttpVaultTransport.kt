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

private const val OK = 200
private const val NO_CONTENT = 204
private const val UNAUTHORIZED = 401
private const val FORBIDDEN = 403
private const val NOT_FOUND = 404
private const val CONFLICT = 409

private val json = Json {
    ignoreUnknownKeys = true
    classDiscriminator = "kind"
}

/** The statuses a caller handles are answers; any other one is an error. */
class HttpVaultTransport(
    private val url: String,
    private val http: Http,
    private val accessToken: suspend () -> String?,
) : VaultTransport {
    override suspend fun load(): RemoteVault? {
        val answer = call("GET", "", setOf(OK, NOT_FOUND))
        return if (answer.status == NOT_FOUND) null else read(answer)
    }

    override suspend fun commit(commit: VaultCommit): Boolean = accepted("POST", "/commits", json.encodeToString(commit))

    override suspend fun addKey(key: StoredKey): Boolean = accepted("POST", "/keys", json.encodeToString(key))

    override suspend fun removePairing(pairId: String): Boolean = accepted("DELETE", "/keys/$pairId")

    private suspend fun accepted(method: String, path: String, body: String? = null): Boolean =
        call(method, path, setOf(NO_CONTENT, CONFLICT), body).status == NO_CONTENT

    private fun read(answer: HttpAnswer): RemoteVault = try {
        json.decodeFromString(answer.body)
    } catch (_: SerializationException) {
        throw VaultHttpError(answer.status)
    }

    private suspend fun call(method: String, path: String, expected: Set<Int>, body: String? = null): HttpAnswer {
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
}
