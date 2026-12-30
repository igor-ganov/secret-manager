package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.isHash
import com.undeadliner.secret.approval.isTerminalId
import com.undeadliner.secret.crypto.AppSigner
import com.undeadliner.secret.crypto.hmac
import com.undeadliner.secret.crypto.joinFields
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import java.net.URI
import java.security.MessageDigest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

const val VISIT_MS: Long = 5 * 60_000L
private const val SECRET_BYTES = 32
private const val MAX_NAME = 64

/** What the owner has decided on the terminal's page. */
sealed interface PageAnswer {
    data class Owner(val account: String, val device: String, val key: String) : PageAnswer
    data object Refused : PageAnswer
}

typealias Fields = List<Pair<String, String>>

private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

private fun originOf(page: String): String = URI(page).run { "$scheme://$rawAuthority" }

/* The page takes 64 characters; half of a pair of surrogates would not be a text. */
private fun shortened(name: String): String = name.take(MAX_NAME).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }

/**
 * One way to the terminal's page and back. The page gets the computer's request, signed by this application, and a value [secret] that
 * exists only for this visit; whoever answers has to know it. It stays in the part of the address that is sent to no server (AP-9.6).
 */
class TerminalVisit(
    question: Waiting.Question,
    private val action: Action.Terminal,
    page: String,
    port: Int,
    private val signer: AppSigner,
    private val now: () -> Long,
    private val secret: ByteArray = randomBytes(SECRET_BYTES),
) {
    private val at = now()
    private val body: ByteArray = JsonObject(
        listOfNotNull<Pair<String, JsonElement>>(
            "v" to JsonPrimitive(1),
            "computer" to JsonPrimitive(action.computer),
            "key" to JsonPrimitive(action.key),
            "login" to JsonPrimitive(action.login),
            action.pinned?.let { "pinned" to JsonPrimitive(it) },
            "askedAt" to JsonPrimitive(question.ask.askedAt),
            "client" to JsonPrimitive(question.clientId),
            "name" to JsonPrimitive(shortened(question.label)),
            "origin" to JsonPrimitive(originOf(page)),
            "at" to JsonPrimitive(at),
            "port" to JsonPrimitive(port),
            "secret" to JsonPrimitive(toBase64url(secret)),
        ).toMap(),
    ).toString().encodeToByteArray()

    private val state: String = toBase64url(sha256(joinFields("rt/v1/connect-state", toBase64url(secret))))

    val address: String = "$page#ask=" + listOf(body, signer.publicKey, signer.sign(body)).joinToString(".", transform = ::toBase64url)

    private fun macOf(vararg said: String): ByteArray = hmac(secret, joinFields("rt/v1/connect-answer", hex(sha256(body)), state, *said))

    /** `null` for anything that is not the page's own answer to this visit, or comes too late. */
    fun read(fields: Fields): PageAnswer? {
        val one = fields.toMap()
        val said = when {
            "refused" in one -> PageAnswer.Refused to arrayOf("refused")
            else -> PageAnswer.Owner(one["account"].orEmpty(), one["device"].orEmpty(), one["key"].orEmpty()).let { it to arrayOf(it.account, it.device, it.key) }
        }
        val isWhole = one.size == fields.size && one["state"] == state && now() - at in 0 until VISIT_MS
        val isSigned = MessageDigest.isEqual(toBase64url(macOf(*said.second)).encodeToByteArray(), one["mac"].orEmpty().encodeToByteArray())
        return said.first.takeIf { isWhole && isSigned && isFit(it) }
    }

    private fun isFit(answer: PageAnswer): Boolean = answer !is PageAnswer.Owner || isTerminalId(answer.account) && isTerminalId(answer.device) && isHash(answer.key)
}
