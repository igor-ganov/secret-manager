package com.undeadliner.secret.crypto

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a sealed text is bound to. JSON keeps the borders between fields, so no two contexts share bytes. The result has to
 * be the same text as `JSON.stringify` gives, since the ciphertext does not open otherwise.
 */
fun bindContext(vararg fields: Any): ByteArray = JsonArray(
    fields.map { field ->
        when (field) {
            is Long -> JsonPrimitive(field)
            is String -> JsonPrimitive(field)
            else -> throw IllegalArgumentException("Only texts and whole numbers can be bound.")
        }
    },
).toString().encodeToByteArray()
