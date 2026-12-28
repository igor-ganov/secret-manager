package com.undeadliner.secret.vault

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface EntryChange {
    val entryId: String

    @Serializable
    @SerialName("put")
    data class Put(override val entryId: String, val version: Long, val body: String) : EntryChange

    @Serializable
    @SerialName("remove")
    data class Remove(override val entryId: String) : EntryChange
}

/** [base] is the revision the change was planned on. */
@Serializable
data class VaultCommit(val base: Long, val manifest: String, val changes: List<EntryChange>)

/** What the server holds once it has accepted the commit. */
fun RemoteVault.after(commit: VaultCommit): RemoteVault = copy(
    revision = commit.base + 1,
    manifest = commit.manifest,
    entries = commit.changes.fold(entries) { rows, change ->
        val others = rows.filterNot { it.entryId == change.entryId }
        when (change) {
            is EntryChange.Put -> others + StoredEntry(change.entryId, change.version, change.body)
            is EntryChange.Remove -> others
        }
    },
)

/** The server as the phone sees it: sealed text in both directions. Trouble on the way is an `IOException`. */
interface VaultTransport {
    /** `null` when there is no vault. */
    suspend fun load(): RemoteVault?

    /** `false` when the vault has moved on from the commit's base. */
    suspend fun commit(commit: VaultCommit): Boolean

    /** `false` when there is a key with this id; it is never replaced. */
    suspend fun addKey(key: StoredKey): Boolean

    /** The used pairing copy is the only key the phone removes by itself. `false` when it is gone already. */
    suspend fun removePairing(pairId: String): Boolean
}

/** The highest revision this phone has met, kept between runs, or a server could show an old state unnoticed. */
interface SeenRevision {
    suspend fun get(): Long
    suspend fun raise(revision: Long)
}
