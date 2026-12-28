package com.undeadliner.secret.vault

class HttpVaultTransport(private val http: VaultHttp) : VaultTransport {
    override suspend fun load(): RemoteVault? {
        val answer = http.call("GET", "", setOf(OK, NOT_FOUND))
        return if (answer.status == NOT_FOUND) null else answer.decoded()
    }

    override suspend fun commit(commit: VaultCommit): Boolean = http.accepted("POST", "/commits", vaultJson.encodeToString(commit))

    override suspend fun addKey(key: StoredKey): Boolean = http.accepted("POST", "/keys", vaultJson.encodeToString(key))

    override suspend fun removePairing(pairId: String): Boolean = http.accepted("DELETE", "/keys/$pairId")
}
