package com.undeadliner.secret.crypto

import java.security.KeyPair
import java.security.MessageDigest

/** A computer and the transcript of its meeting with the phone. */
class MetLink(val vaultId: String, val clientId: String, val transcript: ByteArray)

private fun MetLink.by(agreed: ByteArray): WrappingSecret =
    WrappingSecret(WrappingKind.Link, vaultId, MessageDigest.getInstance("SHA-256").digest(agreed + transcript), clientId)

/** With the pair the phone has shown at the meeting, so that it opens only where the same code was seen. `null` for a key off the curve. */
fun wrapMetLink(met: MetLink, phone: KeyPair, computerKey: ByteArray, linkKey: VaultKey): ByteArray? =
    agreeAsSender(phone, computerKey)?.let { wrapVaultKey(met.by(it), linkKey) }

/** What the computer does; here for the tests of the other side. */
fun unwrapMetLink(met: MetLink, computer: DevicePair, phoneKey: ByteArray, wrapped: ByteArray): VaultKey? =
    agreeAsReceiver(computer, phoneKey)?.let { unwrapVaultKey(met.by(it), wrapped) }
