package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.EntryValue
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.VaultEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TellingTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    private fun entry(name: String, kind: EntryKind) = OpenedEntry("id $name $kind", 1, VaultEntry(name, kind, EntryValue.of("x"), "", ""))

    @Test
    fun `the time is told in the largest unit that has passed whole`() {
        assertEquals(Ago(1, AgoUnit.Minutes), agoOf(now - minute, now))
        assertEquals(Ago(59, AgoUnit.Minutes), agoOf(now - hour + 1, now))
        assertEquals(Ago(1, AgoUnit.Hours), agoOf(now - hour, now))
        assertEquals(Ago(23, AgoUnit.Hours), agoOf(now - day + 1, now))
        assertEquals(Ago(6, AgoUnit.Days), agoOf(now - 7 * day + 1, now))
    }

    @Test
    fun `less than a minute, or a clock that is ahead, is just now`() {
        assertEquals(Ago(0, AgoUnit.Minutes), agoOf(now - minute + 1, now))
        assertEquals(Ago(0, AgoUnit.Minutes), agoOf(now + 5 * minute, now))
    }

    @Test
    fun `a week later only the date says when`() {
        assertNull(agoOf(now - 7 * day, now))
    }

    @Test
    fun `they are called passwords only when every name is one`() {
        val entries = listOf(entry("Mail", EntryKind.Password), entry("Router", EntryKind.Password), entry("Signing", EntryKind.Key))
        assertTrue(areAllPasswords(listOf("Mail", "Router"), entries))
        assertFalse(areAllPasswords(listOf("Mail", "Signing"), entries))
        assertFalse(areAllPasswords(listOf("Mail", "Unknown"), entries))
        assertFalse(areAllPasswords(listOf("Mail"), entries + entry("Mail", EntryKind.Password).copy(entryId = "other")))
    }
}
