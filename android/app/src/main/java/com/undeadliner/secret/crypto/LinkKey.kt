package com.undeadliner.secret.crypto

/** The connected computer a link key belongs to. The label is part of it: a server that renames a computer breaks its requests. */
data class LinkPlace(val vaultId: String, val clientId: String, val label: String)

private const val CHECK_BYTES = 4

/** What a computer gets instead of the vault key. Derived again whenever it is needed, so there is no list of them to keep. */
fun linkKeyOf(vaultKey: VaultKey, place: LinkPlace): VaultKey {
    val raw = vaultKey.use { hkdf(it, bindContext("vault/link/v1", place.vaultId, place.clientId, place.label)) }
    return VaultKey(raw).also { raw.fill(0) }
}

/** The same on both screens only when both hold the same link key; the server cannot learn it. */
fun linkCheckOf(linkKey: VaultKey, place: LinkPlace): String =
    shortCodeOf(linkKey.use { hkdf(it, bindContext("vault/link-check/v1", place.vaultId, place.clientId)) })

/** 32 bits in a form a person compares between two screens: `0A1B 2C3D`. */
fun shortCodeOf(bytes: ByteArray): String =
    bytes.take(CHECK_BYTES).joinToString("") { "%02X".format(it) }.chunked(CHECK_BYTES).joinToString(" ")
