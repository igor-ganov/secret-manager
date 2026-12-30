package com.undeadliner.secret.crypto

/** Seals and opens with a key that the caller does not see. */
interface Sealer {
    fun seal(additionalData: ByteArray, plain: ByteArray): ByteArray

    /** `null` for anything that does not authenticate. */
    fun open(additionalData: ByteArray, sealed: ByteArray): ByteArray?
}

fun sealerOf(key: VaultKey): Sealer = object : Sealer {
    override fun seal(additionalData: ByteArray, plain: ByteArray): ByteArray = encryptBytes(key, additionalData, plain)
    override fun open(additionalData: ByteArray, sealed: ByteArray): ByteArray? = decryptBytes(key, additionalData, sealed)
}
