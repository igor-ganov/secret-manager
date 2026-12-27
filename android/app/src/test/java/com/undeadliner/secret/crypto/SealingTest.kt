package com.undeadliner.secret.crypto

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.bytes
import com.undeadliner.secret.list
import com.undeadliner.secret.number
import com.undeadliner.secret.part
import com.undeadliner.secret.text
import com.undeadliner.secret.withFlippedBit
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SealingTest {
    private val key = Vectors.vaultKey()
    private val place = Vectors.all.part("place").run { EntryPlace(text("vaultId"), text("entryId"), number("version")) }

    @Test
    fun `bound data is the same text as JSON stringify`() {
        Vectors.all.list("contexts").forEach { vector ->
            val fields: List<Any> = vector.jsonObject.list("fields").map { field ->
                field.jsonPrimitive.let { if (it.isString) it.content else it.long }
            }
            assertArrayEquals(vector.bytes("bytes"), bindContext(*fields.toTypedArray()))
        }
    }

    @Test
    fun `padding is the same in both directions`() {
        Vectors.all.list("padding").forEach { vector ->
            assertArrayEquals(vector.bytes("padded"), pad(vector.bytes("body")))
            assertArrayEquals(vector.bytes("body"), unpad(vector.bytes("padded")))
        }
    }

    @Test
    fun `a length beyond the padded text is refused`() {
        assertNull(unpad(ByteArray(3)))
        assertNull(unpad(byteArrayOf(0, 0, 0, 5, 1, 2)))
        assertNull(unpad(byteArrayOf(-1, -1, -1, -1, 1, 2)))
    }

    @Test
    fun `opens entries sealed by the TypeScript`() {
        Vectors.all.list("sealed").forEach { vector ->
            assertArrayEquals(vector.bytes("body"), openEntry(key, place, vector.bytes("sealed")))
        }
    }

    @Test
    fun `an entry opens only in its own place`() {
        val sealed = sealEntry(key, place, "body".encodeToByteArray())
        assertArrayEquals("body".encodeToByteArray(), openEntry(key, place, sealed))
        listOf(place.copy(vaultId = "other"), place.copy(entryId = "entry-2"), place.copy(version = 4)).forEach {
            assertNull(openEntry(key, it, sealed))
        }
    }

    @Test
    fun `any changed bit is noticed`() {
        val sealed = sealEntry(key, place, "body".encodeToByteArray())
        listOf(0, 11, 12, 40, sealed.size - 1).forEach { assertNull(openEntry(key, place, sealed.withFlippedBit(it))) }
        assertNull(openEntry(key, place, sealed.copyOf(27)))
        assertNull(openEntry(key, place, ByteArray(0)))
    }

    @Test
    fun `the same body never seals to the same bytes`() {
        val body = "body".encodeToByteArray()
        assertFalse(sealEntry(key, place, body).contentEquals(sealEntry(key, place, body)))
    }

    @Test
    fun `a wiped key refuses to work instead of sealing with zeros`() {
        val wiped = Vectors.vaultKey().apply(VaultKey::wipe)
        assertThrows(VaultKeyWiped::class.java) { sealEntry(wiped, place, ByteArray(1)) }
    }

    @Test
    fun `base64url without padding, and nothing for other text`() {
        assertEquals("-_8", toBase64url(byteArrayOf(-5, -1)))
        assertArrayEquals(byteArrayOf(-5, -1), fromBase64url("-_8"))
        assertNull(fromBase64url("a b"))
    }
}
