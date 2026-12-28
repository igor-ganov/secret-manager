package com.undeadliner.secret.crypto

import java.security.KeyPair
import java.security.MessageDigest
import java.security.PublicKey
import javax.crypto.KeyAgreement

/** The phone's key pair. The private half stays where it was made and only agrees on a secret with another key. */
interface DevicePair {
    /** Uncompressed point, 65 bytes. */
    val publicKey: ByteArray

    fun agree(theirs: PublicKey): ByteArray
}

/** Both public keys go into the secret, so a copy fits this pair only. */
private fun secretOf(shared: ByteArray, sender: ByteArray, receiver: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(shared + sender + receiver).also { shared.fill(0) }

/** `null` when the other side's bytes are no key of the curve. */
internal fun agreeAsSender(mine: KeyPair, receiver: ByteArray): ByteArray? {
    val theirs = publicKeyOf(receiver) ?: return null
    val shared = KeyAgreement.getInstance("ECDH").run {
        init(mine.private)
        doPhase(theirs, true)
        generateSecret()
    }
    return secretOf(shared, pointOf(mine.public), receiver)
}

internal fun agreeAsReceiver(mine: DevicePair, sender: ByteArray): ByteArray? =
    publicKeyOf(sender)?.let { secretOf(mine.agree(it), sender, mine.publicKey) }

/** Layout: the one-time public key of the wrapping side, then what [wrap] makes of the agreed secret. `null` for a key off the curve. */
internal fun wrapForPublicKey(publicKey: ByteArray, wrap: (agreed: ByteArray) -> ByteArray): ByteArray? {
    val oneTime = oneTimePair()
    return agreeAsSender(oneTime, publicKey)?.let { pointOf(oneTime.public) + wrap(it) }
}

internal fun unwrapWithPair(pair: DevicePair, wrapped: ByteArray, unwrap: (agreed: ByteArray, rest: ByteArray) -> VaultKey?): VaultKey? {
    if (wrapped.size <= PUBLIC_KEY_BYTES) {
        return null
    }
    return agreeAsReceiver(pair, wrapped.copyOf(PUBLIC_KEY_BYTES))?.let { unwrap(it, wrapped.copyOfRange(PUBLIC_KEY_BYTES, wrapped.size)) }
}

fun wrapForDevice(vaultId: String, devicePublicKey: ByteArray, vaultKey: VaultKey): ByteArray? =
    wrapForPublicKey(devicePublicKey) { wrapVaultKey(WrappingSecret(WrappingKind.Device, vaultId, it), vaultKey) }

fun unwrapForDevice(vaultId: String, device: DevicePair, wrapped: ByteArray): VaultKey? =
    unwrapWithPair(device, wrapped) { agreed, rest -> unwrapVaultKey(WrappingSecret(WrappingKind.Device, vaultId, agreed), rest) }
