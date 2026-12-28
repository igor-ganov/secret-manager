package com.undeadliner.secret.crypto

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val HASH_BYTES = 32

internal fun hmac(key: ByteArray, message: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(message)

/** HKDF-SHA-256 (RFC 5869) with a salt of zeros and one block of output, which is all an AES-256 key takes. */
fun hkdf(secret: ByteArray, info: ByteArray): ByteArray = hmac(hmac(ByteArray(HASH_BYTES), secret), info + 1)
