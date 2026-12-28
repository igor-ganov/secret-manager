package com.undeadliner.secret.crypto

import java.security.MessageDigest

/** [connectSecret] is the one-time secret of the link that the computer showed. */
class LinkWrapping(val vaultId: String, val clientId: String, val connectSecret: ByteArray)

private fun LinkWrapping.by(agreed: ByteArray): WrappingSecret =
    WrappingSecret(WrappingKind.Link, vaultId, MessageDigest.getInstance("SHA-256").digest(agreed + connectSecret), clientId)

/**
 * Anybody can wrap a key for a public key. Only who has seen the computer's link can do it with the secret mixed in, so
 * neither the server nor the holder of a sign-in can give a computer a link key of their own. `null` for a key off the curve.
 */
fun wrapLinkKey(at: LinkWrapping, publicKey: ByteArray, linkKey: VaultKey): ByteArray? =
    wrapForPublicKey(publicKey) { wrapVaultKey(at.by(it), linkKey) }

/** What the computer does; here for the tests of the other side. */
fun unwrapLinkKey(at: LinkWrapping, pair: DevicePair, wrapped: ByteArray): VaultKey? =
    unwrapWithPair(pair, wrapped) { agreed, rest -> unwrapVaultKey(at.by(agreed), rest) }
