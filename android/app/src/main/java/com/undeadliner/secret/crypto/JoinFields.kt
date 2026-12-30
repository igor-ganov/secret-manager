package com.undeadliner.secret.crypto

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Each text behind its length, four bytes: the way the terminal binds several fields into one. */
fun joinFields(vararg fields: String): ByteArray = ByteArrayOutputStream().apply {
    fields.map(String::encodeToByteArray).forEach { field ->
        write(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(field.size).array())
        write(field)
    }
}.toByteArray()
