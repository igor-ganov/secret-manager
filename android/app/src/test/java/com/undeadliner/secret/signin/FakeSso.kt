package com.undeadliner.secret.signin

import com.undeadliner.secret.crypto.toBase64url
import java.io.IOException
import java.net.URLDecoder
import kotlinx.coroutines.yield

val CONFIG: SsoConfig = SsoConfig(
    issuer = "https://sso.test",
    clientId = "secret",
    redirectUri = "https://secret.test/auth/console",
    resource = "https://secret.test/api/vault",
)
const val NOW: Long = 1_800_000_000_000

fun queryOf(text: String): Map<String, String> = text.split("&").associate { pair ->
    pair.split("=", limit = 2).map { URLDecoder.decode(it, "UTF-8") }.let { (name, value) -> name to value }
}

/** Issues tokens as the SSO does: a refresh token works once, and a second use ends the session. */
class FakeSso(private val claims: Map<String, String> = emptyMap(), private val header: String = """{"alg":"ES256"}""") {
    var nonce: String = ""
    var issuer: String = CONFIG.issuer
    var broken: HttpAnswer? = null
    var offline: Boolean = false
    val forms: MutableList<Map<String, String>> = mutableListOf()
    var reused: Int = 0
    private var issued = 0

    val http: Http = { request ->
        yield()
        when {
            offline -> throw IOException("offline")
            request.url.endsWith("/.well-known/openid-configuration") -> HttpAnswer(200, discovery())
            else -> token(queryOf(request.body.orEmpty()))
        }
    }

    private fun discovery(): String =
        """{"issuer":"$issuer","authorization_endpoint":"https://sso.test/authorize","token_endpoint":"https://sso.test/token","authorization_response_iss_parameter_supported":true}"""

    private fun token(form: Map<String, String>): HttpAnswer {
        forms += form
        val isStale = form["grant_type"] == "refresh_token" && form["refresh_token"] != "rt-$issued"
        reused += if (isStale) 1 else 0
        return broken ?: if (isStale) HttpAnswer(400, """{"error":"invalid_grant"}""") else HttpAnswer(200, answer())
    }

    private fun answer(): String {
        issued += 1
        return """{"access_token":"at-$issued","token_type":"Bearer","expires_in":300,"refresh_token":"rt-$issued","id_token":"${idToken()}"}"""
    }

    private fun idToken(): String {
        val body = mapOf(
            "iss" to "\"${CONFIG.issuer}\"",
            "aud" to "\"secret\"",
            "sub" to "\"owner\"",
            "exp" to "${NOW / 1000 + 300}",
            "iat" to "${NOW / 1000}",
            "nonce" to "\"$nonce\"",
        ) + claims
        val payload = body.entries.joinToString(",", "{", "}") { (name, value) -> "\"$name\":$value" }
        return listOf(header, payload, "s").joinToString(".") { toBase64url(it.encodeToByteArray()) }
    }
}

class MemoryTokens(var token: String? = null) : TokenStore {
    override suspend fun get(): String? = token
    override suspend fun set(token: String?) {
        this.token = token
    }
}
