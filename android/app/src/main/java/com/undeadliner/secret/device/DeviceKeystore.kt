package com.undeadliner.secret.device

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.undeadliner.secret.crypto.CURVE
import com.undeadliner.secret.crypto.DevicePair
import com.undeadliner.secret.crypto.pointOf
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.KeyAgreement

internal const val KEYSTORE: String = "AndroidKeyStore"

/** How long the key works after the fingerprint. */
private const val VALID_SECONDS = 15

private fun aliasOf(keyId: String): String = "vault-device-$keyId"

internal fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

private class KeystorePair(override val publicKey: ByteArray, private val privateKey: PrivateKey) : DevicePair {
    override fun agree(theirs: PublicKey): ByteArray = KeyAgreement.getInstance("ECDH", KEYSTORE).run {
        init(privateKey)
        doPhase(theirs, true)
        generateSecret()
    }
}

/** The phone's own key: made in the Keystore, never exported, and usable only right after the owner has unlocked it. */
object DeviceKeystore {
    fun create(keyId: String): DevicePair {
        val spec = KeyGenParameterSpec.Builder(aliasOf(keyId), KeyProperties.PURPOSE_AGREE_KEY)
            .setAlgorithmParameterSpec(ECGenParameterSpec(CURVE))
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(VALID_SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
            .build()
        val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).apply { initialize(spec) }.generateKeyPair()
        return KeystorePair(pointOf(pair.public), pair.private)
    }

    /** `null` when the key is gone, for example because the screen lock was removed. */
    fun load(keyId: String): DevicePair? =
        (keyStore().getEntry(aliasOf(keyId), null) as? KeyStore.PrivateKeyEntry)
            ?.let { KeystorePair(pointOf(it.certificate.publicKey), it.privateKey) }

    fun forget(keyId: String): Unit = keyStore().deleteEntry(aliasOf(keyId))
}
