package com.undeadliner.secret.crypto

import java.nio.ByteBuffer

private const val STEP = 256
private const val LENGTH_BYTES = 4

/** 4-byte length, the body, zeros up to the next step: the stored size tells only the step. */
fun pad(body: ByteArray): ByteArray =
    ByteBuffer.allocate((LENGTH_BYTES + body.size + STEP - 1) / STEP * STEP).putInt(body.size).put(body).array()

fun unpad(padded: ByteArray): ByteArray? {
    if (padded.size < LENGTH_BYTES) {
        return null
    }
    val length = ByteBuffer.wrap(padded).getInt()
    return if (length in 0..padded.size - LENGTH_BYTES) padded.copyOfRange(LENGTH_BYTES, LENGTH_BYTES + length) else null
}
