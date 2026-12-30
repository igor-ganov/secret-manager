package com.undeadliner.secret.approval

import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.ConnectClaim
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.Sealer
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.openAsk
import com.undeadliner.secret.crypto.sealerOf
import com.undeadliner.secret.crypto.terminalKeyOf

/** [isConfirmedHere]: the owner has let it in on this phone. The server alone can call any row connected. */
data class Computer(val clientId: String, val label: String, val connectedAt: Long, val isConfirmedHere: Boolean = false)

/** What the phone keeps of a computer that the owner has let in here: another key under the same id is another computer. */
fun confirmationOf(computer: ConnectClaim): String = computer.clientId + " " + computer.publicKey

/* 0.2.0 has kept the id alone. */
fun Set<String>.holds(client: StoredClient): Boolean = confirmationOf(client.claim) in this || client.clientId in this

/** Something that waits for the owner. */
sealed interface Waiting {
    val id: String
    val label: String
    val since: Long

    /** A new computer. [client] is the row the owner sees; what the server shows later has to be the same (design §3). */
    data class NewComputer(val client: StoredClient) : Waiting {
        override val id: String get() = client.clientId
        override val label: String get() = client.label
        override val since: Long get() = client.createdAt
    }

    /** [sealed] is what the server showed; the answer is bound to it. */
    data class Question(
        override val id: String,
        override val label: String,
        override val since: Long,
        val clientId: String,
        val sealed: String,
        val ask: Ask,
        val isConfirmedHere: Boolean = false,
    ) : Waiting {
        val isTerminal: Boolean get() = ask.action is Action.Terminal
    }

    /** A request that does not open: altered on the way, too old, or from a renamed computer. It can only be refused. */
    data class Unreadable(override val id: String, override val label: String, override val since: Long, val clientId: String, val sealed: String, val isTerminal: Boolean = false) : Waiting
}

private const val DAY_MS = 24 * 60 * 60_000L
private const val AHEAD_MS = 5 * 60_000L

/** Design §2: an ask may be 24 hours old and, because clocks differ, 5 minutes ahead. */
fun Ask.isCurrent(now: Long): Boolean = askedAt in now - DAY_MS..now + AHEAD_MS

/** What the server has shown, opened with the keys only this phone can make. */
class OpenedInbox(val waiting: List<Waiting>, val computers: List<Computer>)

class InboxReader(private val vaultKey: VaultKey, private val vaultId: String, private val now: () -> Long) {
    fun read(clients: List<StoredClient>, asks: List<StoredAsk>, answered: Set<String>, confirmed: Set<String> = emptySet()): OpenedInbox {
        val connected = clients.filter(StoredClient::isConnected).associateBy(StoredClient::clientId)
        val fresh = clients.filterNot(StoredClient::isConnected).distinctBy(StoredClient::clientId)
        val computers = connected.values.map { Computer(it.clientId, it.label, it.connectedAt, confirmed.holds(it)) }.sortedBy { it.label.lowercase() }
        val questions = asks.distinctBy(StoredAsk::requestId).filterNot { it.requestId in answered }.mapNotNull { ask -> connected[ask.clientId]?.let { question(it, ask, confirmed.holds(it)) } }
        return OpenedInbox((fresh.map(Waiting::NewComputer) + questions).sortedBy(Waiting::since), computers)
    }

    private fun question(client: StoredClient, stored: StoredAsk, isConfirmedHere: Boolean): Waiting {
        val linkKey = linkKeyOf(vaultKey, LinkPlace(vaultId, client.clientId, client.label))
        val key = sealerOf(if (stored.isTerminal) terminalKeyOf(linkKey) else linkKey)
        return questionOf(key, vaultId, client, stored, isConfirmedHere, now())
    }
}

/** The key and what it opens have to be of the same kind (AP-9.2). */
fun questionOf(key: Sealer, vaultId: String, client: StoredClient, stored: StoredAsk, isConfirmedHere: Boolean, now: Long): Waiting {
    val ask = fromBase64url(stored.ask)
        ?.let { openAsk(key, AskPlace(vaultId, client.clientId, stored.requestId), it) }
        ?.let(::decodeAsk)
        ?.takeIf { it.isCurrent(now) && it.action is Action.Terminal == stored.isTerminal }
    return when (ask) {
        null -> Waiting.Unreadable(stored.requestId, client.label, stored.createdAt, client.clientId, stored.ask, stored.isTerminal)
        else -> Waiting.Question(stored.requestId, client.label, stored.createdAt, client.clientId, stored.ask, ask, isConfirmedHere)
    }
}
