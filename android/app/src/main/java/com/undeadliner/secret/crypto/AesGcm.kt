package com.undeadliner.secret.crypto

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val IV_BYTES = 12
private const val TAG_BYTES = 16

private fun cipher(mode: Int, key: ByteArray, iv: ByteArray, additionalData: ByteArray): Cipher =
    Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, iv))
        updateAAD(additionalData)
    }

/** Layout: 12-byte random IV, then ciphertext with its 16-byte tag. */
fun encryptBytes(key: ByteArray, additionalData: ByteArray, plain: ByteArray): ByteArray {
    val iv = randomBytes(IV_BYTES)
    return iv + cipher(Cipher.ENCRYPT_MODE, key, iv, additionalData).doFinal(plain)
}

/** `null` for anything that does not authenticate; the reason makes no difference to a caller. */
fun decryptBytes(key: ByteArray, additionalData: ByteArray, sealed: ByteArray): ByteArray? =
    if (sealed.size < IV_BYTES + TAG_BYTES) {
        null
    } else {
        try {
            cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(IV_BYTES), additionalData)
                .doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

fun encryptBytes(key: VaultKey, additionalData: ByteArray, plain: ByteArray): ByteArray =
    key.use { encryptBytes(it, additionalData, plain) }

fun decryptBytes(key: VaultKey, additionalData: ByteArray, sealed: ByteArray): ByteArray? =
    key.use { decryptBytes(it, additionalData, sealed) }
