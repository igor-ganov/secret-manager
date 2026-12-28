package com.undeadliner.secret.approval

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.vault.EntryEdit
import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.EntryValue
import com.undeadliner.secret.vault.ExtraFields
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.Plan
import com.undeadliner.secret.vault.StopReason
import com.undeadliner.secret.vault.VaultEntry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChoicesTest {
    private fun entry(name: String, id: String = name) =
        OpenedEntry(id, 1, VaultEntry(name, EntryKind.Password, EntryValue.of("v"), "about", "Home", login = "someone"))

    private val router = entry("Router")
    private val entries = listOf(router, entry("Mail"), entry("Twin", "twin-1"), entry("Twin", "twin-2"))

    @Test
    fun `only the very same name is a match, everything else is left to the owner`() {
        assertEquals(router, exactMatch("Router", entries))
        listOf("router", "Router ", "Route", "Twin", "").forEach { assertNull(it, exactMatch(it, entries)) }
        assertEquals(listOf(Choice.Give("Mail"), Choice.Open), firstChoices(listOf("Mail", "mail"), entries))
    }

    @Test
    fun `an open choice and an entry that is gone give nothing`() {
        val names = listOf("Router", "Mail", "x")
        val items = itemsOf(names, listOf(Choice.Give("Router"), Choice.Give("gone"), Choice.Open), entries)
        assertEquals(listOf(ReadItem.Given("Router", router.entry), ReadItem.Refused("Mail"), ReadItem.Refused("x")), items)
    }

    @Test
    fun `the owner's own pick keeps the name that was asked`() {
        assertEquals(listOf(ReadItem.Given("rooter", router.entry)), itemsOf(listOf("rooter"), listOf(Choice.Give("Router")), entries))
    }

    @Test
    fun `what the computer left empty keeps what is there`() {
        val extra = ExtraFields(JsonObject(mapOf("later" to JsonPrimitive(1))))
        val current = router.entry.copy(extra = extra)
        val asked = VaultEntry("Router", EntryKind.Password, EntryValue.of("new"), "", "")
        assertEquals(current.copy(value = EntryValue.of("new")), proposed(asked, current))
        assertEquals(asked, proposed(asked, null))
        assertEquals("other", proposed(asked.copy(login = "other"), current).login)
    }

    @Test
    fun `saving twice changes nothing, and a taken name stops`() {
        val wanted = router.entry.copy(value = EntryValue.of("new"))
        assertEquals(Plan.Change(listOf(EntryEdit.Put("Router", wanted))), planAskedSave("Router", router.entry, wanted)(entries))
        assertEquals(Plan.Change(emptyList()), planAskedSave("Router", router.entry, wanted)(entries + OpenedEntry("Router", 2, wanted)))
        assertEquals(Plan.Stop(StopReason.NameTaken), planAskedSave("new-id", null, wanted)(entries))
    }

    @Test
    fun `an entry that is another one meanwhile is not saved over`() {
        val wanted = router.entry.copy(login = "new")
        val changed = entries.map { if (it == router) it.copy(entry = it.entry.copy(value = EntryValue.of("newer"))) else it }
        assertEquals(Plan.Stop(StopReason.Changed), planAskedSave("Router", router.entry, wanted)(changed))
        assertEquals(Plan.Stop(StopReason.Gone), planAskedSave("Router", router.entry, wanted)(entries - router))
    }

    @Test
    fun `a new name that looks like an old one is noticed`() {
        assertEquals(listOf("Router"), similarTo("router", entries))
        assertEquals(listOf("Router"), similarTo("Rou\u200bter ", entries))
        assertTrue(similarTo("Routers", entries).isEmpty())
    }

    @Test
    fun `history opens with the vault only, forgets the oldest but no fresh id`() {
        val old = List(300) { Answered("old-$it", NOW - 3 * 24 * 60 * 60_000L, "Laptop", Deed.Read) }
        val fresh = List(250) { Answered("fresh-$it", NOW, "Laptop", Deed.Read, given = listOf("Router")) }
        assertEquals(200, old.with(fresh[0]).size)
        val all = fresh.fold(old) { history, one -> history.with(one) }
        assertEquals(fresh.map(Answered::id).toSet(), all.map(Answered::id).toSet())
        val sealed = sealHistory(Vectors.vaultKey(), Vectors.vaultId, all)
        assertEquals(all, openHistory(Vectors.vaultKey(), Vectors.vaultId, sealed))
        assertEquals(emptyList<Answered>(), openHistory(Vectors.vaultKey(), "other", sealed))
    }
}
