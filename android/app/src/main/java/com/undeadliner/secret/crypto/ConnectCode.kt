package com.undeadliner.secret.crypto

import java.security.MessageDigest

/** What a computer says about itself. Keys, nonces and hashes are bound as the text they were sent as, in base64url. */
data class ConnectClaim(val clientId: String, val label: String, val publicKey: String)

private fun hashOf(context: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(context)

/** The computer's promise: its nonce was fixed before it had seen anything of the phone. */
fun commitOf(claim: ConnectClaim, nonce: String): String = claim.run {
    toBase64url(hashOf(bindContext("vault/connect-commit/v1", clientId, label, publicKey, nonce)))
}

/** Everything both sides have to agree on. */
fun transcriptOf(vaultId: String, claim: ConnectClaim, phoneKey: String, phoneNonce: String, nonce: String): ByteArray = claim.run {
    hashOf(bindContext("vault/connect-code/v1", vaultId, clientId, label, publicKey, phoneKey, phoneNonce, nonce))
}

private const val CODE_BYTES = 6
private const val CODE_DIGITS = 6
private const val CODES = 1_000_000L

fun connectCodeOf(transcript: ByteArray): String =
    transcript.take(CODE_BYTES).fold(0L) { sum, byte -> sum * 256 + byte.toUByte().toLong() }.rem(CODES).toString().padStart(CODE_DIGITS, '0')
