package com.undeadliner.secret.device

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val ALIAS = "session"
private const val IV_BYTES = 12
private const val TAG_BITS = 128

private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
    init(
        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build(),
    )
    generateKey()
}

private fun key(): SecretKey = keyStore().getKey(ALIAS, null) as? SecretKey ?: createKey()

private fun cipher(): Cipher = Cipher.getInstance("AES/GCM/NoPadding")

/** A text only this phone can read back. The Keystore draws the IV itself. */
fun sealText(text: String): ByteArray =
    cipher().apply { init(Cipher.ENCRYPT_MODE, key()) }.run { iv + doFinal(text.encodeToByteArray()) }

fun openText(sealed: ByteArray): String? = try {
    cipher()
        .apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, minOf(IV_BYTES, sealed.size))) }
        .doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        .decodeToString()
} catch (_: GeneralSecurityException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
