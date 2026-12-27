package com.undeadliner.secret.vault

import kotlinx.serialization.Serializable

/** A copy of the vault key, wrapped for one way in. */
@Serializable
data class StoredKey(val keyId: String, val kind: String, val label: String, val wrapped: String)

@Serializable
data class StoredEntry(val entryId: String, val version: Long, val body: String)

/** The whole answer of the server: sealed text only. */
@Serializable
data class RemoteVault(
    val vaultId: String,
    val revision: Long,
    val manifest: String,
    val keys: List<StoredKey>,
    val entries: List<StoredEntry>,
)

const val KIND_DEVICE: String = "device"
const val KIND_RECOVERY: String = "recovery"

/** The copy for one new phone; the server stops showing it after five minutes. */
const val KIND_PAIRING: String = "pairing"

/** A phone that waits for a computer; what is "wrapped" is its public key. The server drops it after an hour. */
const val KIND_REQUEST: String = "request"
