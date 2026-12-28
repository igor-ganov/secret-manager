package com.undeadliner.secret.approval

import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.linkCheckOf
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.openAsk
import com.undeadliner.secret.pairing.fingerprintOf

/** A connected computer. [check] is the code its screen shows as well when both hold the same link key. */
data class Computer(val clientId: String, val label: String, val connectedAt: Long, val check: String)

/** Something that waits for the owner. */
sealed interface Waiting {
    val id: String
    val label: String
    val since: Long

    /** A new computer. The key is the one on the screen, not one that is loaded again later. [check] is shown after the yes. */
    data class NewComputer(
        override val id: String,
        override val label: String,
        override val since: Long,
        val publicKey: String,
        val fingerprint: String,
        val check: String,
    ) : Waiting

    /** [sealed] is what the server showed; the answer is bound to it. */
    data class Question(
        override val id: String,
        override val label: String,
        override val since: Long,
        val clientId: String,
        val sealed: String,
        val ask: Ask,
    ) : Waiting

    /** A request that does not open: altered on the way, too old, or from a renamed computer. It can only be refused. */
    data class Unreadable(override val id: String, override val label: String, override val since: Long, val clientId: String, val sealed: String) : Waiting
}

private const val DAY_MS = 24 * 60 * 60_000L
private const val AHEAD_MS = 5 * 60_000L

/** Design §2: an ask may be 24 hours old and, because clocks differ, 5 minutes ahead. */
fun Ask.isCurrent(now: Long): Boolean = askedAt in now - DAY_MS..now + AHEAD_MS

/** What the server has shown, opened with the keys only this phone can make. */
class OpenedInbox(val waiting: List<Waiting>, val computers: List<Computer>)

class InboxReader(private val vaultKey: VaultKey, private val vaultId: String, private val now: () -> Long) {
    fun read(clients: List<StoredClient>, asks: List<StoredAsk>, answered: Set<String>): OpenedInbox {
        val connected = clients.filter(StoredClient::isConnected).associateBy(StoredClient::clientId)
        val computers = connected.values.map(::computer).sortedBy { it.label.lowercase() }
        val questions = asks.filterNot { it.requestId in answered }.mapNotNull { ask -> connected[ask.clientId]?.let { question(it, ask) } }
        return OpenedInbox((clients.filterNot(StoredClient::isConnected).mapNotNull(::newComputer) + questions).sortedBy(Waiting::since), computers)
    }

    private fun checkOf(client: StoredClient): String =
        LinkPlace(vaultId, client.clientId, client.label).let { linkCheckOf(linkKeyOf(vaultKey, it), it) }

    private fun computer(client: StoredClient): Computer = Computer(client.clientId, client.label, client.connectedAt, checkOf(client))

    private fun newComputer(client: StoredClient): Waiting.NewComputer? = fromBase64url(client.publicKey)?.let {
        Waiting.NewComputer(client.clientId, client.label, client.createdAt, client.publicKey, fingerprintOf(it), checkOf(client))
    }

    private fun question(client: StoredClient, stored: StoredAsk): Waiting {
        val linkKey = linkKeyOf(vaultKey, LinkPlace(vaultId, client.clientId, client.label))
        val ask = fromBase64url(stored.ask)
            ?.let { openAsk(linkKey, AskPlace(vaultId, client.clientId, stored.requestId), it) }
            ?.let(::decodeAsk)
            ?.takeIf { it.isCurrent(now()) }
        return when (ask) {
            null -> Waiting.Unreadable(stored.requestId, client.label, stored.createdAt, client.clientId, stored.ask)
            else -> Waiting.Question(stored.requestId, client.label, stored.createdAt, client.clientId, stored.ask, ask)
        }
    }
}
