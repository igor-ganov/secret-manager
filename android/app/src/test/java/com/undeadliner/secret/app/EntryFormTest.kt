package com.undeadliner.secret.app

import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.EntryValue
import com.undeadliner.secret.vault.ExtraFields
import com.undeadliner.secret.vault.VaultEntry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryFormTest {
    private val extra = ExtraFields(JsonObject(mapOf("later" to JsonPrimitive(1))))
    private val key = VaultEntry(" Key ", EntryKind.Key, EntryValue.of("a\r\nb\n"), "", "", login = "", extra = extra)

    @Test
    fun `an untouched form gives back the same entry, byte for byte`() {
        assertEquals(key, formOf(key).toEntry(key))
        val file = key.copy(value = EntryValue(byteArrayOf(-1, 0)))
        assertNull(formOf(file).value)
        assertEquals(file.copy(name = "x"), formOf(file).copy(name = "x").toEntry(file))
    }

    @Test
    fun `an emptied optional field goes away, and new texts lose stray spaces`() {
        val entry = EntryForm(name = " Mail ", value = " p w ", group = "Home ", login = " me", address = "  ").toEntry(null)
        assertEquals(VaultEntry("Mail", EntryKind.Password, EntryValue.of(" p w "), "", "Home", "me", null, null), entry)
        assertNull(formOf(entry).copy(login = "").toEntry(entry).login)
    }

    @Test
    fun `says what is missing`() {
        assertEquals(setOf(FormProblem.NoName, FormProblem.NoValue), EntryForm(name = " ").problems())
        assertEquals(setOf(FormProblem.NoValue), EntryForm(name = "a", value = " \n").problems())
        assertEquals(setOf(FormProblem.TooLarge), EntryForm(name = "a", value = "я".repeat(EntryValue.MAX_SIZE / 2 + 1)).problems())
        assertTrue(formOf(key.copy(value = EntryValue(byteArrayOf(-1)))).problems().isEmpty())
    }
}
