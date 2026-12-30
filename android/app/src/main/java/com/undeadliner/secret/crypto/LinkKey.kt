package com.undeadliner.secret.crypto

/** The connected computer a link key belongs to. The label is part of it: a server that renames a computer breaks its requests. */
data class LinkPlace(val vaultId: String, val clientId: String, val label: String)

/** What a computer gets instead of the vault key. Derived again whenever it is needed, so there is no list of them to keep. */
fun linkKeyOf(vaultKey: VaultKey, place: LinkPlace): VaultKey {
    val raw = vaultKey.use { hkdf(it, bindContext("vault/link/v1", place.vaultId, place.clientId, place.label)) }
    return VaultKey(raw).also { raw.fill(0) }
}

/** The key for requests of the kind `terminal` alone; the phone may use it while the vault is locked (AP-9.2). */
fun terminalKeyOf(linkKey: VaultKey): VaultKey {
    val raw = linkKey.use { hkdf(it, bindContext("vault/terminal/v1")) }
    return VaultKey(raw).also { raw.fill(0) }
}
