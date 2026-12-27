package com.undeadliner.secret.crypto

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.part
import com.undeadliner.secret.withFlippedBit
import org.junit.Assert.assertEquals
import org.junit.Test

class ManifestTest {
    private val key = Vectors.vaultKey()
    private val sealed = Vectors.all.part("manifest").bytes("sealed")
    private val manifest = Manifest(7, mapOf("entry-1" to 3L, "entry-2" to 1L))

    @Test
    fun `opens the list sealed by the TypeScript`() {
        assertEquals(OpenedManifest.Ok(manifest), openManifest(key, Vectors.vaultId, sealed, 0))
        assertEquals(OpenedManifest.Ok(manifest), openManifest(key, Vectors.vaultId, sealed, 7))
    }

    @Test
    fun `an older list than the phone has seen is refused`() {
        assertEquals(OpenedManifest.RolledBack, openManifest(key, Vectors.vaultId, sealed, 8))
    }

    @Test
    fun `a list of another vault, another key or with a changed bit is unreadable`() {
        assertEquals(OpenedManifest.Unreadable, openManifest(key, "other", sealed, 0))
        assertEquals(OpenedManifest.Unreadable, openManifest(VaultKey(ByteArray(32)), Vectors.vaultId, sealed, 0))
        assertEquals(OpenedManifest.Unreadable, openManifest(key, Vectors.vaultId, sealed.withFlippedBit(30), 0))
    }

    @Test
    fun `a sealed list that is not a list is unreadable`() {
        listOf("[]", "{}", """{"revision":-1,"entries":{}}""", """{"revision":1.5,"entries":{}}""", """{"revision":1,"entries":{"a":"1"}}""", "x")
            .forEach { body ->
                val other = encryptBytes(key, bindContext("vault/manifest/v1", Vectors.vaultId), pad(body.encodeToByteArray()))
                assertEquals(body, OpenedManifest.Unreadable, openManifest(key, Vectors.vaultId, other, 0))
            }
    }

    @Test
    fun `opens what it sealed itself`() {
        assertEquals(OpenedManifest.Ok(manifest), openManifest(key, Vectors.vaultId, sealManifest(key, Vectors.vaultId, manifest), 7))
    }
}
