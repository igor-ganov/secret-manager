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

/**
 * Layout: the one-time public key of the wrapping side, then the wrapped key. `null` for a key off the curve. [kind] says
 * what the key is for: the vault key of a device, or the link key of a computer.
 */
fun wrapForDevice(vaultId: String, devicePublicKey: ByteArray, vaultKey: VaultKey, kind: WrappingKind = WrappingKind.Device): ByteArray? {
    val receiver = publicKeyOf(devicePublicKey) ?: return null
    val oneTime = oneTimePair()
    val sender = pointOf(oneTime.public)
    val shared = KeyAgreement.getInstance("ECDH").run {
        init(oneTime.private)
        doPhase(receiver, true)
        generateSecret()
    }
    val secret = secretOf(shared, sender, devicePublicKey)
    return sender + wrapVaultKey(WrappingSecret(kind, vaultId, secret), vaultKey)
}

fun unwrapForDevice(vaultId: String, device: DevicePair, wrapped: ByteArray, kind: WrappingKind = WrappingKind.Device): VaultKey? {
    if (wrapped.size <= PUBLIC_KEY_BYTES) {
        return null
    }
    val senderRaw = wrapped.copyOf(PUBLIC_KEY_BYTES)
    val sender = publicKeyOf(senderRaw) ?: return null
    val secret = secretOf(device.agree(sender), senderRaw, device.publicKey)
    return unwrapVaultKey(WrappingSecret(kind, vaultId, secret), wrapped.copyOfRange(PUBLIC_KEY_BYTES, wrapped.size))
}
