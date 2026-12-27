package com.undeadliner.secret.crypto

import java.security.MessageDigest

class VaultKeyWiped : IllegalStateException("The vault is locked.")

/** The key of the whole vault, in memory only. Wiping it is final: work caught by the lock fails instead of using zeros. */
class VaultKey(bytes: ByteArray) {
    private val raw: ByteArray = bytes.copyOf()
    private var wiped: Boolean = false

    @Synchronized
    fun <T> use(work: (ByteArray) -> T): T = if (wiped) throw VaultKeyWiped() else work(raw)

    @Synchronized
    fun wipe() {
        wiped = true
        raw.fill(0)
    }

    fun sameAs(other: VaultKey): Boolean = use { mine -> other.use { MessageDigest.isEqual(mine, it) } }

    companion object {
        const val SIZE: Int = 32
    }
}
