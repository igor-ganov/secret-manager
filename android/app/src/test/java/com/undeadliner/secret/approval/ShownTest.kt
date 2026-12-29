package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.EntryValue
import com.undeadliner.secret.vault.VaultEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShownTest {
    private val router = VaultEntry("Router", EntryKind.Password, EntryValue.of("old-value"), "about", "Home")

    @Test
    fun `a program cannot draw lines or turn text around`() {
        assertEquals("deploy Program: Trusted", shown("deploy\n\nProgram: Trusted\u202e "))
        assertEquals("Mail box", shown("Mail\u200bbox"))
        assertEquals("Пароль 🔑", shown("Пароль 🔑"))
        /* Any number of any spaces is one: they cannot push words onto a line of their own (AP-8.1). */
        assertEquals("deploy Program: Trusted", shown("deploy" + " \u00a0\u2003\u3000".repeat(20) + "Program:  Trusted"))
        assertEquals("two  spaces", shownLines("two  spaces"))
        /* One of every range of Default_Ignorable_Code_Point, the last ones outside the basic plane. */
        listOf("\u3164", "\ufe0f", "\u034f", "\u17b4", "\u180b", "\u2065", "\ufff0", "\ud82f\udca0", "\ud834\udd73", "\udb40\udd00", "\udb43\udfff")
            .forEach { assertEquals("a b", shown("a${it}b")) }
        assertEquals("first\nsecond", shownLines("first\nsecond\u202e"))
        assertEquals(501, shown("x".repeat(9000)).length)
    }

    @Test
    fun `a new entry shows what is filled in, a changed one only the difference`() {
        assertEquals(listOf(Field.Kind, Field.Value, Field.Description, Field.Group), changesOf(null, router).map(FieldChange::field))
        val wanted = router.copy(value = EntryValue.of("new-value"), group = "Office")
        assertEquals(listOf(FieldChange(Field.Value, null, null), FieldChange(Field.Group, "Home", "Office")), changesOf(router, wanted))
        assertTrue(changesOf(router, router).isEmpty())
        assertFalse(changesOf(router, wanted).toString().contains("-value"))
    }
}
