package com.undeadliner.secret.approval

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.crypto.ConnectClaim
import com.undeadliner.secret.crypto.VaultKeyWiped
import com.undeadliner.secret.crypto.commitOf
import com.undeadliner.secret.signin.AgentCode
import com.undeadliner.secret.text
import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.EntryValue
import com.undeadliner.secret.vault.MemorySeen
import com.undeadliner.secret.vault.MemoryTransport
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.OpenedVault
import com.undeadliner.secret.vault.Plan
import com.undeadliner.secret.vault.UpdateOutcome
import com.undeadliner.secret.vault.VaultClient
import com.undeadliner.secret.vault.VaultEntry
import com.undeadliner.secret.vault.entryOf
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LINK_REQUEST = "AbCdEfGhIjKlMnOpQrSt_-"

@OptIn(ExperimentalCoroutinesApi::class)
class ApproverTest {
    private val server = MemoryApprovals()
    private val vaultServer = MemoryTransport(Vectors.remote)
    private val vaultKey = Vectors.vaultKey()
    private val client = VaultClient(vaultServer, vaultKey, Vectors.vaultId, MemorySeen()) {}
    private val computer = FakeComputer()
    private val confirmed = mutableListOf<Confirming>()
    private val history = mutableListOf<Answered>()
    private val letIn = mutableListOf<Pair<String, Int>>()
    private val quiet = mutableListOf<String>()
    private val abouts = mutableListOf<String>()
    private var isAlone = false
    private var ownerSays = true
    private var provider: suspend (Action.SignIn) -> AgentCode = { error("not asked") }
    private val namedTo = mutableListOf<String>()
    private val pages = mutableListOf<String>()
    private var hasBrowser = true
    private var wishes: suspend () -> LinkWish? = { error("not asked") }
    private var whileAsking: suspend () -> Unit = {}

    private val phone = object : ApprovingPhone {
        override suspend fun confirm(what: Confirming, about: String): Boolean {
            confirmed += what
            abouts += about
            assertFalse("asked while others wait", isAlone)
            whileAsking()
            return ownerSays
        }

        override suspend fun codeFor(action: Action.SignIn, computer: String): AgentCode {
            namedTo += computer
            assertFalse("signs in while others wait", isAlone)
            return provider(action)
        }

        override suspend fun openLinkPage(request: String): Boolean {
            pages += request
            return hasBrowser
        }

        override suspend fun linkWish(request: String): LinkWish? = wishes()

        override suspend fun alone(work: suspend () -> AnswerOutcome): AnswerOutcome {
            isAlone = true
            return try { work() } finally { isAlone = false }
        }

        override suspend fun save(plan: (List<OpenedEntry>) -> Plan): UpdateOutcome = client.update(plan)
        override suspend fun remember(answered: Answered) {
            history.removeAll { it.id == answered.id }
            history += answered
        }

        override suspend fun recorded(id: String): Answered? = history.find { it.id == id }
        override suspend fun forget(id: String) {
            history.removeAll { it.id == id }
        }

        override suspend fun quieten(clientId: String) {
            quiet += clientId
        }

        override suspend fun rememberComputer(computer: ConnectClaim) {
            letIn += computer.clientId to server.calls
        }
    }

    private val approver = Approver(server, phone, vaultKey, Vectors.vaultId) { NOW }
    private val entries: List<OpenedEntry> = runBlocking { (client.open() as OpenedVault.Ok).entries }
    private val first = entries[0]
    private val second = entries[1]

    private fun question(action: String): Pair<Waiting.Question, StoredAsk> {
        val stored = computer.asks(askJson(action))
        val inbox = InboxReader(Vectors.vaultKey(), Vectors.vaultId) { NOW }.read(listOf(computer.stored()), listOf(stored), emptySet())
        return inbox.waiting.single() as Waiting.Question to stored
    }

    private fun asksFor(vararg names: String): Pair<Waiting.Question, StoredAsk> =
        question(""""action":"read","names":[${names.joinToString(",") { "\"$it\"" }}]""")

    private suspend fun giveFirst(question: Waiting.Question): AnswerOutcome =
        approver.giveEntries(question, listOf(first.entry.name), listOf(Choice.Give(first.entryId)), entries)

    private fun items(answer: JsonObject?): List<JsonObject> = (checkNotNull(answer)["items"] as JsonArray).map { it as JsonObject }

    @Test
    fun `gives what the owner chose, and only the asking computer opens it`() = runTest {
        val (question, stored) = asksFor(first.entry.name, "no such entry")
        val chosen = listOf(Choice.Give(first.entryId), Choice.Refuse)
        assertEquals(AnswerOutcome.Done, approver.giveEntries(question, listOf(first.entry.name, "no such entry"), chosen, entries))
        assertEquals(listOf(Confirming.Grant), confirmed)
        assertEquals(listOf("Office laptop: ${first.entry.name}"), abouts)
        val given = items(computer.opens(stored, server.answers["ask-1"]))
        assertEquals(listOf(setOf("asked", "entry"), setOf("asked", "refused")), given.map { it.keys })
        assertNull(FakeComputer("client-2").opens(stored, server.answers["ask-1"]))
        /* The same request sealed again is another request. */
        assertNull(computer.opens(computer.asks(askJson("\"action\":\"list\"")), server.answers["ask-1"]))
    }

    @Test
    fun `a refused computer for the terminal hears it with the key of that kind, and the phone falls silent about it`() = runTest {
        val stored = computer.asksTerminal()
        val question = InboxReader(Vectors.vaultKey(), Vectors.vaultId) { NOW }.read(listOf(computer.stored()), listOf(stored), emptySet()).waiting.single()
        assertEquals(AnswerOutcome.Done, approver.refuse(question))
        assertEquals("refused", computer.opens(stored, server.answers["ask-1"])?.text("kind"))
        assertEquals(listOf("client-1"), quiet)
        assertEquals(listOf(Deed.Terminal), history.map(Answered::deed))
    }

    @Test
    fun `every grant asks the owner again, and a refused finger sends nothing`() = runTest {
        val (question, _) = asksFor(first.entry.name)
        ownerSays = false
        repeat(2) { assertEquals(AnswerOutcome.OwnerRefused, giveFirst(question)) }
        assertEquals(AnswerOutcome.OwnerRefused, approver.giveNames(question))
        val wanted = first.entry.copy(name = "Never saved")
        assertEquals(AnswerOutcome.OwnerRefused, approver.save(question, "new", null, wanted))
        assertEquals(4, confirmed.size)
        assertEquals(0, server.calls)
        assertEquals(0, vaultServer.commits)
        assertTrue(history.isEmpty())
    }

    private val signInJson = """"action":"sign-in","codeChallenge":"E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM","resources":["https://one.example/api","https://two.example"],"permissions":["members.clients"],"hours":24,"request":"AbCdEfGhIjKlMnOpQrSt_-""""

    @Test
    fun `a sign-in gives the provider's code to the computer that asked, and the history has no code`() = runTest {
        val (question, stored) = question(signInJson)
        val seen = mutableListOf<Action.SignIn>()
        provider = { seen += it; AgentCode.Given("one-time") }
        assertEquals(AnswerOutcome.Done, approver.signIn(question, question.ask.action as Action.SignIn))
        assertEquals("""{"kind":"signed-in","code":"one-time"}""", computer.opens(stored, server.answers["ask-1"]).toString())
        assertEquals(listOf("https://one.example/api", "https://two.example"), seen.single().services)
        assertTrue("the passkey is the finger", confirmed.isEmpty())
        val record = history.single()
        assertEquals(Deed.SignIn to seen.single().services, record.deed to record.given)
        assertFalse(record.toString().contains("one-time"))
    }

    @Test
    fun `the owner allows less and for another time, and the history has both sides`() = runTest {
        val (question, _) = question(signInJson)
        val asked = question.ask.action as Action.SignIn
        val seen = mutableListOf<Action.SignIn>()
        provider = { seen += it; AgentCode.Given("one-time") }
        val chosen = asked.copy(services = asked.services.take(1), permissions = emptyList(), hours = 8)
        assertEquals(AnswerOutcome.Done, approver.signIn(question, chosen))
        assertEquals(chosen, seen.single())
        assertEquals("the name the owner gave the computer", listOf(question.label), namedTo)
        val record = history.single()
        assertEquals(asked.services.take(1) to asked.services.drop(1), record.given to record.refused)
        assertEquals(Triple(emptyList<String>(), asked.permissions, 8), Triple(record.permissions, record.refusedPermissions, record.hours))
    }

    @Test
    fun `a sign-in without a code sends nothing, and the request stays`() = runTest {
        val (question, _) = question(signInJson)
        listOf(AgentCode.Closed, AgentCode.Refused, AgentCode.TimedOut, AgentCode.NoBrowser).forEach { why ->
            provider = { why }
            assertEquals(AnswerOutcome.NotSignedIn(why), approver.signIn(question, question.ask.action as Action.SignIn))
        }
        assertEquals(0, server.calls)
        assertTrue(history.isEmpty())
    }

    @Test
    fun `a vault that locks during the sign-in keeps the code`() {
        val (question, _) = question(signInJson)
        provider = { vaultKey.wipe(); AgentCode.Given("one-time") }
        assertThrows(VaultKeyWiped::class.java) { runBlocking { approver.signIn(question, question.ask.action as Action.SignIn) } }
        assertEquals(0, server.calls)
    }

    private val linkJson = """"action":"member-link","request":"$LINK_REQUEST""""
    private val wish = LinkWish("Laptop", "Anna", "Library", 7, canMake = true)
    private val made = wish.copy(made = MadeLink(1, "open"))

    @Test
    fun `a link is made on the provider's page, and the computer hears only that it was`() = runTest {
        val (question, stored) = question(linkJson)
        wishes = { made }
        assertEquals(AnswerOutcome.Done, approver.memberLink(question, LINK_REQUEST, wish))
        assertEquals(listOf(LINK_REQUEST), pages)
        assertEquals("""{"kind":"link-made"}""", computer.opens(stored, server.answers["ask-1"]).toString())
        assertTrue("the passkey is the finger", confirmed.isEmpty())
        assertEquals(Deed.MemberLink to listOf("Anna", "Library"), history.single().let { it.deed to it.given })
    }

    @Test
    fun `without a link nothing is sent and the request stays`() = runTest {
        val (question, _) = question(linkJson)
        wishes = { wish }
        assertEquals(AnswerOutcome.OwnerRefused, approver.memberLink(question, LINK_REQUEST, wish))
        wishes = { made.copy(made = MadeLink(1, "cancelled")) }
        assertEquals(AnswerOutcome.OwnerRefused, approver.memberLink(question, LINK_REQUEST, wish))
        wishes = { null }
        assertEquals(AnswerOutcome.Ended, approver.memberLink(question, LINK_REQUEST, wish))
        wishes = { throw IOException("offline") }
        assertThrows(IOException::class.java) { runBlocking { approver.memberLink(question, LINK_REQUEST, wish) } }
        hasBrowser = false
        assertEquals(AnswerOutcome.NotSignedIn(AgentCode.NoBrowser), approver.memberLink(question, LINK_REQUEST, wish))
        assertEquals(0, server.calls)
        assertTrue(history.isEmpty())
    }

    @Test
    fun `closing the page without another link does not count as one`() = runTest {
        val (question, _) = question(linkJson)
        wishes = { made }
        assertEquals(AnswerOutcome.OwnerRefused, approver.memberLink(question, LINK_REQUEST, made, isAnother = true))
        assertEquals(0, server.calls)
        wishes = { made.copy(made = MadeLink(made.made!!.at + 60, "open")) }
        assertEquals(AnswerOutcome.Done, approver.memberLink(question, LINK_REQUEST, made, isAnother = true))
        assertEquals(listOf(LINK_REQUEST, LINK_REQUEST), pages)
    }

    /** The application locked, or was ended, while the owner was sending the link: the request is still here when he is back. */
    @Test
    fun `a link that was made while the application was locked is told without a new one`() = runTest {
        val (question, stored) = question(linkJson)
        wishes = { made }
        assertEquals(AnswerOutcome.Done, approver.memberLink(question, LINK_REQUEST, made))
        assertTrue("another link would cancel the one he has sent", pages.isEmpty())
        assertEquals("""{"kind":"link-made"}""", computer.opens(stored, server.answers["ask-1"]).toString())
    }

    @Test
    fun `a link that was made before is told without opening the page again`() = runTest {
        val (question, _) = question(linkJson)
        wishes = { made.copy(canMake = false) }
        assertEquals(AnswerOutcome.Done, approver.memberLink(question, LINK_REQUEST, made.copy(canMake = false)))
        assertTrue(pages.isEmpty())
    }

    @Test
    fun `a request of an unknown kind can be refused`() = runTest {
        val (question, stored) = question("\"action\":\"remove\"")
        assertEquals(AnswerOutcome.Done, approver.refuse(question))
        assertEquals("""{"kind":"refused"}""", computer.opens(stored, server.answers["ask-1"]).toString())
        assertFalse(history.single().isGranted)
    }

    @Test
    fun `refusing needs no finger`() = runTest {
        val (question, stored) = asksFor(first.entry.name)
        assertEquals(AnswerOutcome.Done, approver.refuse(question))
        assertTrue(confirmed.isEmpty())
        assertEquals("""{"kind":"refused"}""", computer.opens(stored, server.answers["ask-1"]).toString())
        assertEquals(listOf(first.entry.name), history.single().refused)
        assertFalse(history.single().isGranted)
    }

    @Test
    fun `an application that locks while it asks gives nothing`() {
        val (question, _) = asksFor(first.entry.name)
        whileAsking = { vaultKey.wipe() }
        assertThrows(VaultKeyWiped::class.java) {
            runBlocking { giveFirst(question) }
        }
        assertEquals(0, server.calls)
    }

    @Test
    fun `a question that the owner leaves sends nothing`() = runTest {
        val (question, _) = asksFor(first.entry.name)
        whileAsking = { awaitCancellation() }
        val asking = launch { giveFirst(question) }
        runCurrent()
        asking.cancelAndJoin()
        assertEquals(listOf(Confirming.Grant), confirmed)
        assertEquals(0, server.calls)
    }

    @Test
    fun `gives the value of now, and nothing when the entry is another one`() = runTest {
        val (question, stored) = asksFor(first.entry.name)
        val seen = entries.map { if (it == first) it.copy(entry = it.entry.copy(value = EntryValue.of("older"))) else it }
        val give = listOf(Choice.Give(first.entryId))
        val renamed = entries.map { if (it == first) it.copy(entry = it.entry.copy(login = "another")) else it }
        assertEquals(AnswerOutcome.Changed, approver.giveEntries(question, listOf(first.entry.name), give, renamed))
        assertEquals(0, server.calls)
        assertEquals(AnswerOutcome.Done, approver.giveEntries(question, listOf(first.entry.name), give, seen))
        val given = items(computer.opens(stored, server.answers["ask-1"])).single()["entry"] as JsonObject
        assertEquals(first.entry, entryOf(given))
    }

    @Test
    fun `a grant whose arrival nobody knows is in the history`() = runTest {
        val (question, _) = asksFor(first.entry.name)
        server.isLosingReplies = true
        assertThrows(IOException::class.java) { runBlocking { giveFirst(question) } }
        assertEquals(listOf(true to true), history.map { it.isGranted to it.isUnsure })
        server.isLosingReplies = false
        assertEquals(AnswerOutcome.Ended, giveFirst(question))
        assertEquals("still not known to have failed", listOf(true to true), history.map { it.isGranted to it.isUnsure })
    }

    @Test
    fun `an answer the server has not taken is not in the history`() = runTest {
        val (question, _) = asksFor(first.entry.name)
        server.refusal = NoRoomForAnswer()
        assertThrows(IOException::class.java) { runBlocking { giveFirst(question) } }
        assertTrue(history.isEmpty())
        server.refusal = null
        assertEquals(AnswerOutcome.Done, giveFirst(question))
        assertEquals(listOf(true to false), history.map { it.isGranted to it.isUnsure })
    }

    @Test
    fun `a request is answered once, and the second try is not in the history`() = runTest {
        val (question, _) = asksFor(first.entry.name)
        approver.refuse(question)
        assertEquals(AnswerOutcome.Ended, giveFirst(question))
        assertEquals(listOf(false), history.map(Answered::isGranted))
    }

    @Test
    fun `a list has names, groups and descriptions, and no value`() = runTest {
        val (question, stored) = question("\"action\":\"list\"")
        approver.giveNames(question)
        val given = items(computer.opens(stored, server.answers["ask-1"]))
        assertEquals(entries.size, given.size)
        assertEquals(setOf(setOf("name", "group", "description", "kind")), given.map { it.keys }.toSet())
    }

    @Test
    fun `saves by the rules of the vault, then answers`() = runTest {
        val (question, stored) = question("\"action\":\"list\"")
        val wanted = VaultEntry("From the computer", EntryKind.Password, EntryValue.of("s3cret"), "demo", "Projects")
        assertEquals(AnswerOutcome.Done, approver.save(question, "new", null, wanted))
        assertEquals(wanted, (client.open() as OpenedVault.Ok).entries.single { it.entryId == "new" }.entry)
        assertEquals("""{"kind":"saved","name":"From the computer"}""", computer.opens(stored, server.answers["ask-1"]).toString())
        assertFalse(history.toString().contains("s3cret"))
        /* The answer was lost on the way: pressing again must not add a second entry. */
        val commits = vaultServer.commits
        server.answers.clear()
        assertEquals(AnswerOutcome.Done, approver.save(question, "another-id", null, wanted))
        assertEquals(commits, vaultServer.commits)
    }

    @Test
    fun `an entry that was not saved is not answered as saved`() = runTest {
        val (question, _) = question("\"action\":\"list\"")
        val outcome = approver.save(question, "new", null, second.entry.copy(name = first.entry.name))
        assertTrue(outcome is AnswerOutcome.NotSaved)
        assertTrue(server.answers.isEmpty())
    }

    private suspend fun meets(row: StoredClient): MetComputer {
        val own = PhoneMeeting(row)
        server.clients += row
        server.meet(row.clientId, own.phoneKey, own.phoneNonce)
        server.clients.replaceAll(computer::putsNonce)
        return (meetingLook(Vectors.vaultId, own, server.clients()) as MeetingLook.Met).computer
    }

    @Test
    fun `a new computer gets a link key and never the vault key`() = runTest {
        val met = meets(computer.stored(connectedAt = 0))
        val row = server.clients.single()
        assertEquals(AnswerOutcome.Done, approver.connect(met))
        assertEquals(listOf(Confirming.Connect), confirmed)
        assertTrue(server.clients().clients.single().isConnected)
        /* Kept before it is sent: when the answer of the server is lost, the owner has still let it in here. */
        assertEquals(listOf(computer.clientId to 0), letIn)
        val received = computer.receives(server.links[computer.clientId], row)
        assertTrue(computer.holds(received))
        assertFalse(received?.sameAs(Vectors.vaultKey()) == true)
        /* Bound to the code: with another meeting it does not open. */
        assertNull(computer.receives(server.links[computer.clientId], row.copy(phoneNonce = PhoneMeeting(row).phoneNonce)))
    }

    @Test
    fun `a key off the curve connects nothing`() = runTest {
        val nonce = "A".repeat(43)
        val claim = ConnectClaim("client-1", "Bad", "AAAA")
        val shown = StoredClient("client-1", "Bad", "AAAA", NOW, 0, commitOf(claim, nonce))
        val own = PhoneMeeting(shown)
        val row = shown.copy(phoneKey = own.phoneKey, phoneNonce = own.phoneNonce, nonce = nonce)
        val met = meetingLook(Vectors.vaultId, own, Clients(NOW, listOf(row))) as MeetingLook.Met
        assertEquals(AnswerOutcome.BadKey, approver.connect(met.computer))
        assertEquals(0, server.calls)
    }

    @Test
    fun `disconnecting asks the owner, turning away does not`() = runTest {
        server.clients += computer.stored()
        val connected = Computer(computer.clientId, computer.label, NOW)
        assertEquals(AnswerOutcome.Done, approver.disconnect(connected))
        assertEquals(AnswerOutcome.Ended, approver.disconnect(connected))
        assertEquals(AnswerOutcome.Done, approver.removeKey("other-device", "Tablet"))
        assertEquals(List(3) { Confirming.Disconnect }, confirmed)
        ownerSays = false
        assertEquals(AnswerOutcome.OwnerRefused, approver.removeKey("third-device", "Tablet"))
        assertEquals(listOf("other-device"), server.removedKeys)
    }

    @Test
    fun `what does not fit is marked, the rest is given`() {
        val large = first.entry.copy(value = EntryValue(ByteArray(900)))
        val items = listOf(ReadItem.Given("a", large), ReadItem.Given("b", large), ReadItem.Given("c", second.entry), ReadItem.Refused("d"))
        val names = fitted(items, max = 2200).items.map { it::class.simpleName }
        assertEquals(listOf("Given", "TooLarge", "Given", "Refused"), names)
        assertEquals(items, fitted(items).items)
    }
}
