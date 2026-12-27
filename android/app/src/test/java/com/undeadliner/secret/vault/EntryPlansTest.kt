package com.undeadliner.secret.vault

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryPlansTest {
    private val mail = VaultEntry("Mail", EntryKind.Password, EntryValue.of("one"), "Bills", "Home", login = "me")
    private val opened = OpenedEntry("1", 4, mail)
    private val other = OpenedEntry("2", 1, mail.copy(name = "Router", group = "Дача", description = "Модем", login = null))

    private fun saved(plan: Plan): VaultEntry = ((plan as Plan.Change).edits.single() as EntryEdit.Put).entry

    @Test
    fun `keeps what another device changed in fields the owner did not touch`() {
        val draft = mail.copy(value = EntryValue.of("two"))
        val current = opened.copy(version = 5, entry = mail.copy(group = "Moved", login = null))
        assertEquals(mail.copy(value = EntryValue.of("two"), group = "Moved", login = null), saved(planSave("1", mail, draft)(listOf(current))))
    }

    @Test
    fun `unknown fields stay as the other device left them`() {
        val newer = ExtraFields(JsonObject(mapOf("later" to JsonPrimitive(1))))
        val current = opened.copy(entry = mail.copy(extra = newer))
        assertEquals(newer, saved(planSave("1", mail, mail.copy(name = "x"))(listOf(current))).extra)
    }

    @Test
    fun `an entry removed elsewhere is not brought back unasked`() {
        assertEquals(Plan.Stop(StopReason.Gone), planSave("1", mail, mail.copy(name = "x"))(listOf(other)))
        assertEquals(Plan.Stop(StopReason.Gone), planRemove("1")(listOf(other)))
    }

    @Test
    fun `a name belongs to one entry`() {
        assertEquals(Plan.Stop(StopReason.NameTaken), planSave("3", null, mail)(listOf(opened, other)))
        assertEquals(Plan.Stop(StopReason.NameTaken), planSave("2", other.entry, other.entry.copy(name = "Mail"))(listOf(opened, other)))
        assertEquals(mail, saved(planSave("1", mail, mail)(listOf(opened, other))))
    }

    @Test
    fun `saving a new entry twice changes it instead of doubling it`() {
        assertEquals(mail, saved(planSave("1", null, mail)(listOf(opened))))
    }

    @Test
    fun `finds by every word in name, description, group and login`() {
        val all = listOf(opened, other)
        assertEquals(all, search(all, "  ", null))
        assertEquals(listOf(other), search(all, "дача МОД", null))
        assertEquals(listOf(opened), search(all, "me bil", null))
        assertEquals(emptyList<OpenedEntry>(), search(all, "one", null))
        assertEquals(listOf(opened), search(all, "", "Home"))
        assertEquals(emptyList<OpenedEntry>(), search(all, "router", "Home"))
    }

    @Test
    fun `groups are in order, the entries without one last`() {
        val loose = OpenedEntry("3", 1, mail.copy(name = "a", group = ""))
        val lower = OpenedEntry("4", 1, mail.copy(name = "alarm"))
        assertEquals(listOf("Home", "Дача", ""), grouped(listOf(loose, other, opened, lower)).keys.toList())
        assertEquals(listOf(lower, opened), grouped(listOf(opened, lower))["Home"])
    }

    @Test
    fun `a value is text only when it is whole UTF-8 of a readable size`() {
        assertEquals("ключ\r\n", EntryValue.of("ключ\r\n").text())
        assertNull(EntryValue(byteArrayOf(-61, 40)).text())
        assertNull(EntryValue(byteArrayOf(65, 0, 66)).text())
        assertNull(EntryValue(ByteArray(EntryValue.MAX_SHOWN + 1) { 65 }).text())
        assertArrayEquals(byteArrayOf(-61, 40), EntryValue(byteArrayOf(-61, 40)).bytes())
    }

    @Test
    fun `a password has the asked length and every asked kind of character`() {
        val recipe = PasswordRecipe(length = 8, letters = true, digits = true, symbols = true)
        repeat(300) {
            val password = createPassword(recipe)
            assertEquals(8, password.length)
            assertTrue(password.any(Char::isUpperCase) && password.any(Char::isLowerCase) && password.any(Char::isDigit))
            assertTrue(password.any { !it.isLetterOrDigit() })
        }
        assertTrue(createPassword(recipe.copy(letters = false, symbols = false)).all(Char::isDigit))
        assertEquals(300, List(300) { createPassword(recipe.copy(length = 20)) }.toSet().size)
    }
}
