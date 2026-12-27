package com.undeadliner.secret.vault

/** A server for tests: `state` may be replaced to play one that lies, `beforeCommit` to let another device be faster. */
class MemoryTransport(var state: RemoteVault?) : VaultTransport {
    var commits: Int = 0
    var beforeCommit: () -> Unit = {}
    val log: MutableList<String> = mutableListOf()

    override suspend fun load(): RemoteVault? = state

    override suspend fun commit(commit: VaultCommit): Boolean {
        commits += 1
        beforeCommit()
        val current = state
        if (current?.revision != commit.base) {
            return false
        }
        state = current.after(commit)
        return true
    }

    override suspend fun addKey(key: StoredKey): Boolean {
        log += "add ${key.keyId}"
        val current = checkNotNull(state)
        val isNew = current.keys.none { it.keyId == key.keyId }
        if (isNew) {
            state = current.copy(keys = current.keys + key)
        }
        return isNew
    }

    override suspend fun removePairing(pairId: String): Boolean {
        log += "remove $pairId"
        val current = checkNotNull(state)
        state = current.copy(keys = current.keys.filterNot { it.keyId == pairId })
        return state != current
    }
}

class MemorySeen(var highest: Long = 0) : SeenRevision {
    override suspend fun get(): Long = highest

    override suspend fun raise(revision: Long) {
        highest = maxOf(highest, revision)
    }
}
