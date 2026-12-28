package com.undeadliner.secret.crypto

enum class WrappingKind(val word: String) { Device("device"), Recovery("recovery"), Pairing("pairing"), Link("link") }

/**
 * What opens a wrapped copy of a key: 32 bytes of real randomness, never a password a person made up. [clientId] is there for
 * the link key of a computer only.
 */
class WrappingSecret(val kind: WrappingKind, val vaultId: String, val secret: ByteArray, val clientId: String? = null)

private fun contextOf(by: WrappingSecret): ByteArray = bindContext("vault/${by.kind.word}/v1", *listOfNotNull(by.vaultId, by.clientId).toTypedArray())

fun wrapVaultKey(by: WrappingSecret, vaultKey: VaultKey): ByteArray =
    contextOf(by).let { context -> vaultKey.use { encryptBytes(hkdf(by.secret, context), context, it) } }

fun unwrapVaultKey(by: WrappingSecret, wrapped: ByteArray): VaultKey? {
    val context = contextOf(by)
    val raw = decryptBytes(hkdf(by.secret, context), context, wrapped) ?: return null
    return raw.takeIf { it.size == VaultKey.SIZE }?.let(::VaultKey).also { raw.fill(0) }
}
