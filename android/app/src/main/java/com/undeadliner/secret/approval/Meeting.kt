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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

private const val NONCE_BYTES = 32
private const val AWAY_MS = 30_000L
private const val LOOK_MS = 1_000L
private const val MAX_OPENINGS = 3

/**
 * The phone's half of a meeting, and the row the owner saw when it was made. Both stay for the whole request: a new half would be
 * another guess for a server that lies, and another row for an old half would let it search for a wanted code.
 */
class PhoneMeeting(val shown: StoredClient) {
    internal val pair: KeyPair = oneTimePair()
    val phoneKey: String = toBase64url(pointOf(pair.public))
    val phoneNonce: String = toBase64url(randomBytes(NONCE_BYTES))
    private val openings = AtomicInteger()
    val isTired: Boolean get() = openings.get() > MAX_OPENINGS

    internal fun opened(): PhoneMeeting = apply { openings.incrementAndGet() }
}

/** The meetings of this process, in memory only. They outlive the lock. */
class Meetings {
    private val made = ConcurrentHashMap<String, PhoneMeeting>()

    /** Called once for every opening of the page. */
    fun open(client: StoredClient): PhoneMeeting = made.getOrPut(client.clientId) { PhoneMeeting(client) }.opened()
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

    /** Opened again and again, and the computer has never answered. */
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
        row.phoneKey != own.phoneKey || row.phoneNonce != own.phoneNonce -> MeetingLook.Taken
        row.nonce.isEmpty() && own.isTired -> MeetingLook.Silent
        row.nonce.isEmpty() -> MeetingLook.Waiting(isAway = answer.now - maxOf(row.seenAt, row.createdAt) > AWAY_MS)
        else -> MetComputer.of(vaultId, row, own)?.let(MeetingLook::Met) ?: MeetingLook.Broken
    }
}

/** Puts the phone's half and looks until there is a code or no hope for one. */
fun meetingLooks(transport: ApprovalTransport, vaultId: String, own: PhoneMeeting): Flow<MeetingLook> = flow {
    var isPut = false
    do {
        val look = try {
            /* A refusal is explained by the row itself. */
            if (!isPut) transport.meet(own.shown.clientId, own.phoneKey, own.phoneNonce)
            isPut = true
            meetingLook(vaultId, own, transport.clients())
        } catch (error: IOException) {
            MeetingLook.Trouble(error)
        }
        emit(look)
        if (!look.isLast) delay(LOOK_MS)
    } while (!look.isLast)
}.distinctUntilChanged { old, new -> old == new || old is MeetingLook.Trouble && new is MeetingLook.Trouble }
