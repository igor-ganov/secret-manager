package com.undeadliner.secret.device

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import com.undeadliner.secret.crypto.AppSigner
import com.undeadliner.secret.crypto.CURVE
import com.undeadliner.secret.crypto.Sealer
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.pointOf
import com.undeadliner.secret.crypto.rawSignatureOf
import com.undeadliner.secret.terminal.TerminalKeys
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val PREFIX = "terminal-ask-"
private const val SIGNER = "terminal-app"
private const val IV_BYTES = 12
private const val TAG_BITS = 128
private const val TAG_BYTES = 16

/** The Keystore draws the IV itself; the layout is that of `encryptBytes`. */
private class KeystoreSealer(private val key: SecretKey) : Sealer {
    private fun cipher(): Cipher = Cipher.getInstance("AES/GCM/NoPadding")

    override fun seal(additionalData: ByteArray, plain: ByteArray): ByteArray =
        cipher().apply { init(Cipher.ENCRYPT_MODE, key); updateAAD(additionalData) }.run { iv + doFinal(plain) }

    override fun open(additionalData: ByteArray, sealed: ByteArray): ByteArray? = if (sealed.size < IV_BYTES + TAG_BYTES) {
        null
    } else {
        try {
            cipher().apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES)); updateAAD(additionalData) }
                .doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        } catch (_: GeneralSecurityException) {
            null
        }
    }
}

/** Put into the Keystore by the open vault, never read back, and of use only while the phone is unlocked (AP-9.11). */
object TerminalKeystore : TerminalKeys {
    override fun keep(clientId: String, key: VaultKey) {
        val protection = KeyProtection.Builder(KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUnlockedDeviceRequired(true)
            .build()
        key.use { keyStore().setEntry(PREFIX + clientId, KeyStore.SecretKeyEntry(SecretKeySpec(it, "AES")), protection) }
    }

    override fun find(clientId: String): Sealer? = (keyStore().getKey(PREFIX + clientId, null) as? SecretKey)?.let(::KeystoreSealer)

    override fun forget(clientId: String): Unit = keyStore().deleteEntry(PREFIX + clientId)
}

/** The key by which the terminal's page knows this application on this phone. */
object TerminalSigner : AppSigner {
    private fun create() {
        val spec = KeyGenParameterSpec.Builder(SIGNER, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec(CURVE))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUnlockedDeviceRequired(true)
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).apply { initialize(spec) }.generateKeyPair()
    }

    private fun entry(): KeyStore.PrivateKeyEntry {
        if (!keyStore().containsAlias(SIGNER)) create()
        return keyStore().getEntry(SIGNER, null) as KeyStore.PrivateKeyEntry
    }

    override val publicKey: ByteArray get() = pointOf(entry().certificate.publicKey)

    override fun sign(body: ByteArray): ByteArray =
        rawSignatureOf(Signature.getInstance("SHA256withECDSA").run { initSign(entry().privateKey); update(body); sign() })

    fun forget(): Unit = keyStore().deleteEntry(SIGNER)
}
