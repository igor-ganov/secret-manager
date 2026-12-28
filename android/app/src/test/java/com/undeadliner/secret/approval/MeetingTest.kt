package com.undeadliner.secret.approval

import com.undeadliner.secret.Vectors
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MeetingTest {
    private val server = MemoryApprovals()
    private val computer = FakeComputer()
    private val shown = computer.stored(connectedAt = 0)
    private val own = PhoneMeeting()
    private val looks = mutableListOf<MeetingLook>()

    init {
        server.clients += shown
    }

    private fun TestScope.open(meeting: PhoneMeeting = own) = launch { meetingLooks(server, Vectors.vaultId, shown, meeting).toList(looks) }

    private fun change(what: StoredClient.() -> StoredClient) = server.clients.replaceAll { it.what() }

    @Test
    fun `both sides come to the same code`() = runTest {
        open()
        advanceTimeBy(5_000)
        assertEquals(listOf(MeetingLook.Waiting(isAway = false)), looks)
        change(computer::putsNonce)
        advanceTimeBy(5_000)
        val met = (looks.last() as MeetingLook.Met).computer
        assertEquals(computer.codeFor(server.clients.single()), met.code)
        assertEquals(6, met.code.length)
    }

    @Test
    fun `it is one meeting, however often the way to the server breaks`() = runTest {
        server.refusal = IOException("no network")
        val opened = open()
        advanceTimeBy(5_000)
        assertTrue(looks.single() is MeetingLook.Trouble)
        server.refusal = null
        advanceTimeBy(5_000)
        assertEquals(MeetingLook.Waiting(isAway = false), looks.last())
        assertEquals(setOf(own.phoneKey to own.phoneNonce), server.meetings.toSet())
        opened.cancel()
    }

    @Test
    fun `says when the computer does not look any more, and goes on when it is back`() = runTest {
        open()
        server.now = NOW + 30_001
        advanceTimeBy(3_000)
        assertEquals(MeetingLook.Waiting(isAway = true), looks.last())
        change { computer.putsNonce(copy(seenAt = server.now)) }
        advanceTimeBy(3_000)
        assertTrue(looks.last() is MeetingLook.Met)
    }

    @Test
    fun `a nonce that is not the promised one gives no code`() = runTest {
        open()
        advanceTimeBy(3_000)
        change { copy(nonce = "A".repeat(43)) }
        advanceTimeBy(3_000)
        assertEquals(MeetingLook.Broken, looks.last())
    }

    @Test
    fun `a row that is not any more what the owner sees gives no code`() {
        val now = { row: StoredClient -> meetingLook(Vectors.vaultId, shown, own, Clients(NOW, listOf(row))) }
        val met = computer.putsNonce(shown.copy(phoneKey = own.phoneKey, phoneNonce = own.phoneNonce))
        assertTrue(now(met) is MeetingLook.Met)
        assertEquals(MeetingLook.Broken, now(met.copy(label = "Another")))
        assertEquals(MeetingLook.Broken, now(met.copy(publicKey = FakeComputer().stored().publicKey)))
        assertEquals(MeetingLook.Broken, now(met.copy(commit = FakeComputer().stored().commit)))
        assertEquals(MeetingLook.Taken, now(met.copy(phoneKey = PhoneMeeting().phoneKey)))
        assertEquals(MeetingLook.Taken, now(met.copy(phoneNonce = PhoneMeeting().phoneNonce)))
        assertEquals(MeetingLook.Gone, now(met.copy(connectedAt = NOW)))
        assertEquals(MeetingLook.Gone, now(met.copy(clientId = "other")))
    }

    @Test
    fun `the same meeting opened again shows the same code, another one shows none`() = runTest {
        open()
        advanceTimeBy(3_000)
        change(computer::putsNonce)
        advanceTimeBy(3_000)
        open()
        advanceTimeBy(3_000)
        val codes = looks.filterIsInstance<MeetingLook.Met>().map { it.computer.code }
        assertEquals(2, codes.size)
        assertEquals(1, codes.toSet().size)
        open(PhoneMeeting())
        advanceTimeBy(3_000)
        assertEquals(MeetingLook.Taken, looks.last())
    }
}
