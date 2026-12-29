package com.undeadliner.secret.approval

import com.undeadliner.secret.signin.Http
import com.undeadliner.secret.signin.HttpRequest
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The link that a request has made already: when, in seconds, and `open`, `used`, `cancelled` or `expired`. */
@Serializable
data class MadeLink(val at: Long, val state: String)

/** Another member has the same name; this tells which one it is. */
@Serializable
data class Twin(val joinedAt: Long, val email: String? = null)

/** What the provider knows about a request for a member's link (AP-7.2). The link itself is never here. */
@Serializable
data class LinkWish(
    val computer: String,
    val member: String,
    val app: String,
    val days: Int,
    /** Whether the owner can still make a link for it. */
    val canMake: Boolean,
    val twin: Twin? = null,
    val made: MadeLink? = null,
) {
    /** A link that works or has worked. */
    val isMade: Boolean get() = made?.state in setOf("open", "used")
}

private const val OK = 200
private const val NOT_FOUND = 404
private val READER = Json { ignoreUnknownKeys = true }

/** The provider's side of a member's link: its words by the id of the request, and its page. No token goes along (AP-7.1). */
class LinkRequests(private val issuer: String, private val http: Http) {
    /** The page where the owner makes the link with his passkey. */
    fun pageOf(request: String): String = "$issuer/link-request?r=$request"

    /** `null` when the provider does not know the request, or not any more. */
    suspend fun look(request: String): LinkWish? {
        val answer = http(HttpRequest("GET", "$issuer/v1/app/link-requests/$request"))
        return when (answer.status) {
            OK -> read(answer.body)
            NOT_FOUND -> null
            else -> throw IOException("The provider answered ${answer.status}.")
        }
    }

    private fun read(body: String): LinkWish = try {
        READER.decodeFromString(body)
    } catch (error: SerializationException) {
        throw IOException("The provider's answer is of another shape.", error)
    }
}
