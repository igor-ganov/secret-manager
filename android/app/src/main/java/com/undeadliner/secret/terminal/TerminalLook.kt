package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.StoredAsk
import com.undeadliner.secret.approval.StoredClient
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.questionOf

/** What waits. [unknown] are the names of computers this phone holds no key for: not let in here, or the vault was not open since. */
data class TerminalLook(val requests: List<Waiting.Question> = emptyList(), val unfit: List<Waiting.Unreadable> = emptyList(), val unknown: List<String> = emptyList())

fun lookOf(clients: List<StoredClient>, asks: List<StoredAsk>, memory: TerminalMemory, keys: TerminalKeys, vaultId: String, now: Long): TerminalLook {
    val connected = clients.filter(StoredClient::isConnected).associateBy(StoredClient::clientId)
    val answered = memory.answered.map { it.id }.toSet()
    val open = asks.filter { it.isTerminal && it.requestId !in answered }.distinctBy(StoredAsk::requestId).mapNotNull { ask -> connected[ask.clientId]?.let { it to ask } }
    val opened = open.map { (client, ask) ->
        val key = keys.find(client.clientId).takeIf { knownOf(client) in memory.computers }
        client to key?.let { questionOf(it, vaultId, client, ask, isConfirmedHere = true, now) }
    }
    val waiting = opened.mapNotNull { it.second }
    return TerminalLook(
        /* The latest of one computer: it has taken the others back, whatever the server shows. */
        requests = waiting.filterIsInstance<Waiting.Question>().sortedByDescending { it.ask.askedAt }.distinctBy(Waiting.Question::clientId),
        unfit = waiting.filterIsInstance<Waiting.Unreadable>(),
        unknown = opened.filter { it.second == null }.map { it.first.label }.distinct(),
    )
}

/** Whether a notification is due: not when all that waits is from computers the owner has just refused. */
fun isWorthTelling(asks: List<StoredAsk>, memory: TerminalMemory, now: Long): Boolean {
    val answered = memory.answered.map { it.id }.toSet()
    return asks.any { it.isTerminal && it.requestId !in answered && !memory.isQuiet(it.clientId, now) }
}
