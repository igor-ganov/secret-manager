package com.undeadliner.secret.crypto

private const val KEY_BYTES = 32
private const val CHECK_BYTES = 3
private const val TYPED_LENGTH = (KEY_BYTES + CHECK_BYTES) * 8 / 5
private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
private const val POLYNOMIAL = 0x864cfb
private const val START = 0xb704ce

private fun shift(crc: Int): Int = ((crc shl 1) xor (if (crc and 0x800000 == 0) 0 else POLYNOMIAL)) and 0xffffff

/** CRC-24 (OpenPGP): catches typing mistakes, protects from nothing else. */
fun crc24(bytes: ByteArray): Int = bytes.fold(START) { crc, byte ->
    (1..8).fold(crc xor ((byte.toInt() and 0xff) shl 16)) { shifted, _ -> shift(shifted) }
}

/** Whole groups of 8 characters, 5 bytes each; [digits] are already known to be in the alphabet. */
private fun bytesOf(digits: List<Int>): ByteArray = digits.chunked(8).flatMap { group ->
    val bits = group.fold(0L) { sum, digit -> (sum shl 5) or digit.toLong() }
    (4 downTo 0).map { (bits shr (it * 8)).toByte() }
}.toByteArray()

private fun checkOf(key: ByteArray): ByteArray = crc24(key).let { byteArrayOf((it shr 16).toByte(), (it shr 8).toByte(), it.toByte()) }

/** The key on paper: 256 bits and a check in base32, with any spaces and dashes. `null` when mistyped. */
fun parseRecoveryKey(typed: String): ByteArray? {
    val digits = typed.uppercase().filterNot { it.isWhitespace() || it == '-' }.map(ALPHABET::indexOf)
    if (digits.size != TYPED_LENGTH || -1 in digits) {
        return null
    }
    val bytes = bytesOf(digits)
    val key = bytes.copyOf(KEY_BYTES)
    return key.takeIf { checkOf(it).contentEquals(bytes.copyOfRange(KEY_BYTES, bytes.size)) }
}
