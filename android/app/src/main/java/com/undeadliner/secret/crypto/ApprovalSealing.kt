package com.undeadliner.secret.crypto

import java.security.MessageDigest

/** The request a sealed message belongs to; opened as another one it fails. */
data class AskPlace(val vaultId: String, val clientId: String, val requestId: String)

/** The exact bytes of the ask are part of it: a server cannot show one request and use the answer for another. */
private fun answerContext(place: AskPlace, sealedAsk: ByteArray): ByteArray = place.run {
    bindContext("vault/answer/v1", vaultId, clientId, requestId, toBase64url(MessageDigest.getInstance("SHA-256").digest(sealedAsk)))
}

fun openAsk(key: Sealer, place: AskPlace, sealedAsk: ByteArray): ByteArray? =
    key.open(place.run { bindContext("vault/ask/v1", vaultId, clientId, requestId) }, sealedAsk)?.let(::unpad)

fun openAsk(linkKey: VaultKey, place: AskPlace, sealedAsk: ByteArray): ByteArray? = openAsk(sealerOf(linkKey), place, sealedAsk)

fun sealAnswer(key: Sealer, place: AskPlace, sealedAsk: ByteArray, answer: ByteArray): ByteArray =
    key.seal(answerContext(place, sealedAsk), pad(answer))

fun sealAnswer(linkKey: VaultKey, place: AskPlace, sealedAsk: ByteArray, answer: ByteArray): ByteArray =
    sealAnswer(sealerOf(linkKey), place, sealedAsk, answer)
