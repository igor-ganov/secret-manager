package com.undeadliner.secret.crypto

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

/** Layout: the one-time public key of the wrapping side, then what [wrap] makes of the agreed secret. `null` for a key off the curve. */
internal fun wrapForPublicKey(publicKey: ByteArray, wrap: (agreed: ByteArray) -> ByteArray): ByteArray? {
    val receiver = publicKeyOf(publicKey) ?: return null
    val oneTime = oneTimePair()
    val sender = pointOf(oneTime.public)
    val shared = KeyAgreement.getInstance("ECDH").run {
        init(oneTime.private)
        doPhase(receiver, true)
        generateSecret()
    }
    return sender + wrap(secretOf(shared, sender, publicKey))
}

internal fun unwrapWithPair(pair: DevicePair, wrapped: ByteArray, unwrap: (agreed: ByteArray, rest: ByteArray) -> VaultKey?): VaultKey? {
    if (wrapped.size <= PUBLIC_KEY_BYTES) {
        return null
    }
    val senderRaw = wrapped.copyOf(PUBLIC_KEY_BYTES)
    val sender = publicKeyOf(senderRaw) ?: return null
    return unwrap(secretOf(pair.agree(sender), senderRaw, pair.publicKey), wrapped.copyOfRange(PUBLIC_KEY_BYTES, wrapped.size))
}

fun wrapForDevice(vaultId: String, devicePublicKey: ByteArray, vaultKey: VaultKey): ByteArray? =
    wrapForPublicKey(devicePublicKey) { wrapVaultKey(WrappingSecret(WrappingKind.Device, vaultId, it), vaultKey) }

fun unwrapForDevice(vaultId: String, device: DevicePair, wrapped: ByteArray): VaultKey? =
    unwrapWithPair(device, wrapped) { agreed, rest -> unwrapVaultKey(WrappingSecret(WrappingKind.Device, vaultId, agreed), rest) }
