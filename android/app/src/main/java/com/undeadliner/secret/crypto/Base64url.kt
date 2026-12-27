package com.undeadliner.secret.crypto

import java.security.SecureRandom
import java.util.Base64

private val random = SecureRandom()

fun randomBytes(length: Int): ByteArray = ByteArray(length).also(random::nextBytes)

fun toBase64url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

/** `null` for text that is not base64url. */
fun fromBase64url(text: String): ByteArray? = try {
    Base64.getUrlDecoder().decode(text)
} catch (_: IllegalArgumentException) {
    null
}
