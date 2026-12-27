package com.undeadliner.secret.vault

import com.undeadliner.secret.crypto.EntryPlace
import com.undeadliner.secret.crypto.Manifest
import com.undeadliner.secret.crypto.OpenedManifest
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.openEntry
import com.undeadliner.secret.crypto.openManifest

data class OpenedEntry(val entryId: String, val version: Long, val entry: VaultEntry)

enum class Refusal {
    NoVault,

    /** The key does not fit, or the list of entries is damaged. */
    Unreadable,

    /** The server shows an older state than this phone has seen. */
    RolledBack,

    /** The rows are not the ones the sealed list names. */
    Tampered,
}

sealed interface OpenedVault {
    data class Ok(val remote: RemoteVault, val manifest: Manifest, val entries: List<OpenedEntry>) : OpenedVault
    data class Refused(val why: Refusal) : OpenedVault
}

private fun matches(manifest: Manifest, remote: RemoteVault): Boolean =
    manifest.revision == remote.revision &&
        remote.entries.size == manifest.entries.size &&
        remote.entries.associate { it.entryId to it.version } == manifest.entries

private fun openRow(key: VaultKey, vaultId: String, row: StoredEntry): OpenedEntry? =
    fromBase64url(row.body)
        ?.let { openEntry(key, EntryPlace(vaultId, row.entryId, row.version), it) }
        ?.let(::decodeEntry)
        ?.let { OpenedEntry(row.entryId, row.version, it) }

private fun openRows(key: VaultKey, vaultId: String, remote: RemoteVault, manifest: Manifest): OpenedVault {
    val entries = if (matches(manifest, remote)) remote.entries.mapNotNull { openRow(key, vaultId, it) } else null
    return if (entries?.size == remote.entries.size) {
        OpenedVault.Ok(remote, manifest, entries)
    } else {
        OpenedVault.Refused(Refusal.Tampered)
    }
}

/** Nothing is shown unless the whole answer agrees with the sealed list. */
fun openRemoteVault(key: VaultKey, remote: RemoteVault, vaultId: String, lastSeen: Long): OpenedVault =
    when (val list = fromBase64url(remote.manifest)?.let { openManifest(key, vaultId, it, lastSeen) }) {
        null, OpenedManifest.Unreadable -> OpenedVault.Refused(Refusal.Unreadable)
        OpenedManifest.RolledBack -> OpenedVault.Refused(Refusal.RolledBack)
        is OpenedManifest.Ok -> openRows(key, vaultId, remote, list.manifest)
    }
