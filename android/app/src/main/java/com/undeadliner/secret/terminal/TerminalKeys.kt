package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.StoredClient
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.Sealer
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.terminalKeyOf

/** The keys for this kind of request, one for each computer (AP-9.11). */
interface TerminalKeys {
    fun keep(clientId: String, key: VaultKey)
    fun find(clientId: String): Sealer?
    fun forget(clientId: String)
}

/** Only the open vault can do this. [confirmed] are the computers that are connected and were let in on this phone; the others lose their key. */
suspend fun renewKeys(memories: TerminalMemories, keys: TerminalKeys, vaultKey: VaultKey, vaultId: String, confirmed: List<StoredClient>) {
    val before = memories.get().computers
    val now = confirmed.map(::knownOf)
    before.filterNot { old -> now.any { it.clientId == old.clientId } }.forEach { keys.forget(it.clientId) }
    now.filterNot { it in before && keys.find(it.clientId) != null }.forEach { computer ->
        val linkKey = linkKeyOf(vaultKey, LinkPlace(vaultId, computer.clientId, computer.label))
        val key = terminalKeyOf(linkKey)
        keys.keep(computer.clientId, key)
        key.wipe()
        linkKey.wipe()
    }
    memories.change { it.copy(computers = now) }
}

/** The computer was disconnected, or the phone was. */
suspend fun forgetKey(memories: TerminalMemories, keys: TerminalKeys, clientId: String) {
    keys.forget(clientId)
    memories.change { memory -> memory.copy(computers = memory.computers.filterNot { it.clientId == clientId }) }
}
