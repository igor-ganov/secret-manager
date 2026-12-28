package com.undeadliner.secret.approval

import com.undeadliner.secret.crypto.ConnectClaim
import com.undeadliner.secret.crypto.MetLink
import com.undeadliner.secret.crypto.commitOf
import com.undeadliner.secret.crypto.connectCodeOf
import com.undeadliner.secret.crypto.oneTimePair
import com.undeadliner.secret.crypto.pointOf
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.transcriptOf
import java.io.IOException
import java.security.KeyPair
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val NONCE_BYTES = 32
private const val AWAY_MS = 30_000L
private const val LOOK_MS = 1_000L
private const val MAX_OPENINGS = 3
private const val MAX_COUNTS = 200

/**
 * The phone's half of a meeting, and the row the owner saw when it was made. Both stay for the whole request: a new half would be
 * another guess for a server that lies, and another row for an old half would let it search for a wanted code.
 */
class PhoneMeeting(val shown: StoredClient) {
    internal val pair: KeyPair = oneTimePair()
    val phoneKey: String = toBase64url(pointOf(pair.public))
    val phoneNonce: String = toBase64url(randomBytes(NONCE_BYTES))

    /** Opened so often without a nonce that it is over. The nonce may still come for this half, but no new half goes out. */
    @Volatile
    var isTired: Boolean = false
        internal set
}

/** How often each request was opened, kept over a restart. */
interface OpeningCounts {
    suspend fun get(): Map<String, Int>
    suspend fun set(counts: Map<String, Int>)
}

/** The meetings of this process: the halves are in memory only and outlive the lock. */
class Meetings(private val counts: OpeningCounts) {
    private val oneAtATime = Mutex()
    private val made = mutableMapOf<String, PhoneMeeting>()

    /**
     * One opening of the page. Somebody in between who holds the nonce back when the code does not suit him gets a new guess
     * with a new half, so the openings are counted, and written down before the half goes out.
     */
    suspend fun open(client: StoredClient): PhoneMeeting = oneAtATime.withLock {
        val before = counts.get()
        val times = (before[client.clientId] ?: 0) + 1
        counts.set((before - client.clientId + (client.clientId to times)).entries.toList().takeLast(MAX_COUNTS).associate { it.toPair() })
        made.getOrPut(client.clientId) { PhoneMeeting(client) }.apply { isTired = times > MAX_OPENINGS }
    }
}

/** A computer that has kept its promise; only its [code] on both screens shows that nobody stands in between. */
class MetComputer private constructor(val claim: ConnectClaim, val code: String, internal val link: MetLink, internal val own: PhoneMeeting) {
    companion object {
        /** `null` when the nonce is not the promised one. */
        fun of(vaultId: String, client: StoredClient, own: PhoneMeeting): MetComputer? {
            val transcript = transcriptOf(vaultId, client.claim, own.phoneKey, own.phoneNonce, client.nonce)
            return MetComputer(client.claim, connectCodeOf(transcript), MetLink(vaultId, client.clientId, transcript), own)
                .takeIf { commitOf(client.claim, client.nonce) == client.commit }
        }
    }
}

sealed interface MeetingLook {
    data class Waiting(val isAway: Boolean) : MeetingLook

    /** The way to the server is broken; it goes on by itself. */
    class Trouble(val error: IOException) : MeetingLook
    class Met(val computer: MetComputer) : MeetingLook

    /** The nonce, the name or the key is not what was promised: somebody stands in between. */
    data object Broken : MeetingLook

    /** The computer has met another phone, or this one before it was started anew. */
    data object Taken : MeetingLook

    /** Opened three times, and the computer has never answered: the phone has refused it by itself. */
    data object Silent : MeetingLook
    data object Gone : MeetingLook
}

val MeetingLook.isLast: Boolean get() = this !is MeetingLook.Waiting && this !is MeetingLook.Trouble

/** A server may not put another row in the place of the one the owner looks at. */
fun meetingLook(vaultId: String, own: PhoneMeeting, answer: Clients): MeetingLook {
    val shown = own.shown
    val row = answer.clients.find { it.clientId == shown.clientId && !it.isConnected }
    return when {
        row == null -> MeetingLook.Gone
        row.claim != shown.claim || row.commit != shown.commit -> MeetingLook.Broken
        own.isTired && (row.phoneKey != own.phoneKey || row.nonce.isEmpty()) -> MeetingLook.Silent
        row.phoneKey != own.phoneKey || row.phoneNonce != own.phoneNonce -> MeetingLook.Taken
        row.nonce.isEmpty() -> MeetingLook.Waiting(isAway = answer.now - maxOf(row.seenAt, row.createdAt) > AWAY_MS)
        else -> MetComputer.of(vaultId, row, own)?.let(MeetingLook::Met) ?: MeetingLook.Broken
    }
}

/**
 * Puts the phone's half and looks until there is a code or no hope for one. The flow is one opening of the page: collected again,
 * after a look at another application, it goes on with it. [turnAway] refuses the request at the server.
 */
fun meetingLooks(transport: ApprovalTransport, vaultId: String, turnAway: suspend () -> Unit, open: suspend () -> PhoneMeeting): Flow<MeetingLook> {
    var opened: PhoneMeeting? = null
    var isPut = false

    suspend fun look(): MeetingLook {
        val own = opened ?: open().also { opened = it }
        /* A refusal is explained by the row itself. */
        if (!isPut && !own.isTired) transport.meet(own.shown.clientId, own.phoneKey, own.phoneNonce)
        isPut = true
        return meetingLook(vaultId, own, transport.clients()).also { if (it == MeetingLook.Silent) turnAway() }
    }
    return flow {
        do {
            val look = try {
                look()
            } catch (error: IOException) {
                MeetingLook.Trouble(error)
            }
            emit(look)
            if (!look.isLast) delay(LOOK_MS)
        } while (!look.isLast)
    }.distinctUntilChanged { old, new -> old == new || old is MeetingLook.Trouble && new is MeetingLook.Trouble }
}
