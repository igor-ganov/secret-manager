package com.undeadliner.secret.crypto

/** The key by which another page knows this application. */
interface AppSigner {
    /** The uncompressed point, 65 bytes. */
    val publicKey: ByteArray

    /** ECDSA with SHA-256, as r and s of 32 bytes each. */
    fun sign(body: ByteArray): ByteArray
}

private const val NUMBER_BYTES = 32
private const val FIRST_NUMBER = 3

private fun fixed(number: ByteArray): ByteArray = ByteArray(maxOf(0, NUMBER_BYTES - number.size)) + number.takeLast(NUMBER_BYTES)

/** Java writes the two numbers as DER, browsers read them side by side. For P-256 every length fits one byte. */
fun rawSignatureOf(der: ByteArray): ByteArray {
    val first = der[FIRST_NUMBER].toInt()
    val r = der.copyOfRange(FIRST_NUMBER + 1, FIRST_NUMBER + 1 + first)
    val s = der.copyOfRange(FIRST_NUMBER + 1 + first + 2, der.size)
    return fixed(r) + fixed(s)
}
