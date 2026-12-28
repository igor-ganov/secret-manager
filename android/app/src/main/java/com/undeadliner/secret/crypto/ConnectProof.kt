package com.undeadliner.secret.crypto

import java.security.MessageDigest

/** What a computer says about itself when it asks to be connected; [publicKey] as it is written, in base64url. */
data class ConnectRequest(val clientId: String, val label: String, val publicKey: String)

/** Only who has seen the link on the computer's screen can make it, so the server cannot put another key or name in. */
fun connectProofOf(secret: ByteArray, request: ConnectRequest): ByteArray = request.run {
    hmac(hkdf(secret, bindContext("vault/connect/v1", clientId)), bindContext("vault/connect-request/v1", clientId, label, publicKey))
}

fun isProofOf(secret: ByteArray, request: ConnectRequest, proof: ByteArray): Boolean =
    MessageDigest.isEqual(connectProofOf(secret, request), proof)
