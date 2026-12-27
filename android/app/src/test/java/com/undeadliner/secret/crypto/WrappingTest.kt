package com.undeadliner.secret.crypto

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.number
import com.undeadliner.secret.text
import com.undeadliner.secret.vectorPair
import com.undeadliner.secret.withFlippedBit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WrappingTest {
    private val vaultId = Vectors.vaultId
    private val key = Vectors.vaultKey()

    private fun assertVaultKey(opened: VaultKey?) = assertTrue(checkNotNull(opened).sameAs(key))

    @Test
    fun `opens the copies made by the TypeScript`() {
        assertVaultKey(unwrapVaultKey(WrappingSecret(WrappingKind.Recovery, vaultId, Vectors.recovery.bytes("key")), Vectors.recovery.bytes("wrapped")))
        assertVaultKey(unwrapVaultKey(WrappingSecret(WrappingKind.Pairing, vaultId, Vectors.pairing.bytes("secret")), Vectors.pairing.bytes("wrapped")))
        assertVaultKey(unwrapForDevice(vaultId, vectorPair(), Vectors.device.bytes("wrapped")))
    }

    @Test
    fun `a copy opens only as its own kind, for its own vault`() {
        val secret = Vectors.pairing.bytes("secret")
        val wrapped = Vectors.pairing.bytes("wrapped")
        assertNull(unwrapVaultKey(WrappingSecret(WrappingKind.Device, vaultId, secret), wrapped))
        assertNull(unwrapVaultKey(WrappingSecret(WrappingKind.Recovery, vaultId, secret), wrapped))
        assertNull(unwrapVaultKey(WrappingSecret(WrappingKind.Pairing, "other", secret), wrapped))
        assertNull(unwrapVaultKey(WrappingSecret(WrappingKind.Pairing, vaultId, secret.withFlippedBit(0)), wrapped))
        assertNull(unwrapVaultKey(WrappingSecret(WrappingKind.Pairing, vaultId, secret), wrapped.withFlippedBit(20)))
    }

    @Test
    fun `a copy for the phone opens with the phone's key only`() {
        val wrapped = checkNotNull(wrapForDevice(vaultId, vectorPair().publicKey, key))
        assertVaultKey(unwrapForDevice(vaultId, vectorPair(), wrapped))
        assertNull(unwrapForDevice("other", vectorPair(), wrapped))
        assertNull(unwrapForDevice(vaultId, vectorPair(), wrapped.withFlippedBit(80)))
        assertNull(unwrapForDevice(vaultId, vectorPair(), ByteArray(10)))
    }

    @Test
    fun `a public key off the curve is refused`() {
        val good = vectorPair().publicKey
        assertNotNull(publicKeyOf(good))
        assertArrayEquals(good, pointOf(checkNotNull(publicKeyOf(good))))
        listOf(good.withFlippedBit(64), good.withFlippedBit(0), good.copyOf(64), ByteArray(65).also { it[0] = 4 }).forEach {
            assertNull(publicKeyOf(it))
            assertNull(wrapForDevice(vaultId, it, key))
        }
    }

    @Test
    fun `reads the recovery key as a person types it`() {
        val typed = Vectors.recovery.text("typed")
        val bytes = Vectors.recovery.bytes("key")
        assertEquals(Vectors.recovery.number("crc"), crc24(bytes).toLong())
        listOf(typed, typed.lowercase(), typed.replace("-", " "), " ${typed.replace("-", "")}\n").forEach {
            assertArrayEquals(bytes, parseRecoveryKey(it))
        }
    }

    @Test
    fun `a mistyped recovery key is refused`() {
        val typed = Vectors.recovery.text("typed")
        val swapped = (if (typed.first() == 'A') "B" else "A") + typed.drop(1)
        listOf(swapped, typed.dropLast(1), "$typed-AAAA", "1$typed".dropLast(1), "", "ключ").forEach { assertNull(it, parseRecoveryKey(it)) }
    }
}
