package com.undeadliner.secret.vault

import com.undeadliner.secret.crypto.EntryPlace
import com.undeadliner.secret.crypto.Manifest
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.sealEntry
import com.undeadliner.secret.crypto.sealManifest
import com.undeadliner.secret.crypto.toBase64url
import java.io.IOException

sealed interface EntryEdit {
    val entryId: String

    data class Put(override val entryId: String, val entry: VaultEntry) : EntryEdit
    data class Remove(override val entryId: String) : EntryEdit
}

enum class StopReason {
    /** Another entry has this name. */
    NameTaken,

    /** Another device has removed the entry. */
    Gone,

    /** It is not any more what the owner has seen. */
    Changed,

    /** The server does not take an entry of this size. */
    TooLarge,
}

sealed interface Plan {
    data class Change(val edits: List<EntryEdit>) : Plan
    data class Stop(val why: StopReason) : Plan
}

sealed interface UpdateOutcome {
    data class Saved(val vault: OpenedVault.Ok) : UpdateOutcome
    data class Stopped(val why: StopReason) : UpdateOutcome
    data class Refused(val why: Refusal) : UpdateOutcome

    /** Other devices kept being faster. */
    data object Busy : UpdateOutcome

    /** The server took the change, but did not give it back the same. */
    data object NotVerified : UpdateOutcome
}

private const val ATTEMPTS = 5

/* The longest sealed body the server takes. */
private const val MAX_BODY = 1_900_000

private fun EntryChange.isTooLarge(): Boolean = this is EntryChange.Put && body.length > MAX_BODY

private fun EntryEdit.isTooLarge(): Boolean = this is EntryEdit.Put && entry.value.size > EntryValue.MAX_SIZE

/** Another device may have written after [sent]; only what it did not touch must still be the same. */
private fun OpenedVault.Ok.holds(sent: OpenedVault.Ok, edits: List<EntryEdit>): Boolean =
    if (manifest.revision == sent.manifest.revision) {
        manifest == sent.manifest && entries.toSet() == sent.entries.toSet()
    } else {
        edits.all { edit ->
            val here = entries.find { it.entryId == edit.entryId }
            val mine = sent.entries.find { it.entryId == edit.entryId }
            here == null || mine == null || here == mine || here.version > mine.version
        }
    }

private fun Manifest.after(edits: List<EntryEdit>): Manifest = Manifest(
    revision = revision + 1,
    entries = edits.fold(entries) { versions, edit ->
        when (edit) {
            is EntryEdit.Put -> versions + (edit.entryId to (versions[edit.entryId] ?: 0) + 1)
            is EntryEdit.Remove -> versions - edit.entryId
        }
    },
)

/** [keep] gets every answer that opened, sealed as it came, before the seen revision grows. */
class VaultClient(
    private val transport: VaultTransport,
    private val vaultKey: VaultKey,
    private val vaultId: String,
    private val seen: SeenRevision,
    private val keep: suspend (RemoteVault) -> Unit,
) {
    suspend fun open(): OpenedVault {
        val remote = transport.load() ?: return OpenedVault.Refused(Refusal.NoVault)
        return openRemoteVault(vaultKey, remote, vaultId, seen.get()).also { if (it is OpenedVault.Ok) remember(it) }
    }

    /** [plan] gets the current entries and says what to change; when another device was faster it is asked again. */
    suspend fun update(plan: (List<OpenedEntry>) -> Plan): UpdateOutcome = attempt(plan, ATTEMPTS)

    private suspend fun remember(vault: OpenedVault.Ok) {
        keep(vault.remote)
        seen.raise(vault.manifest.revision)
    }

    private suspend fun attempt(plan: (List<OpenedEntry>) -> Plan, left: Int): UpdateOutcome =
        when (val opened = open()) {
            is OpenedVault.Refused -> UpdateOutcome.Refused(opened.why)
            is OpenedVault.Ok -> when (val planned = plan(opened.entries)) {
                is Plan.Stop -> UpdateOutcome.Stopped(planned.why)
                is Plan.Change -> if (planned.edits.isEmpty()) UpdateOutcome.Saved(opened) else send(opened, planned.edits, plan, left)
            }
        }

    private suspend fun send(
        opened: OpenedVault.Ok,
        edits: List<EntryEdit>,
        plan: (List<OpenedEntry>) -> Plan,
        left: Int,
    ): UpdateOutcome {
        val commit = commitOf(opened.manifest, edits)
        if (edits.any(EntryEdit::isTooLarge) || commit.changes.any(EntryChange::isTooLarge)) {
            return UpdateOutcome.Stopped(StopReason.TooLarge)
        }
        /* Opened before it is sent: what does not open again must not reach the server. */
        val next = openRemoteVault(vaultKey, opened.remote.after(commit), vaultId, opened.manifest.revision + 1)
        check(next is OpenedVault.Ok) { "The sealed change does not open." }
        return when {
            transport.commit(commit) -> verified(next, edits)
            left > 1 -> attempt(plan, left - 1)
            else -> UpdateOutcome.Busy
        }
    }

    /** "Saved" is said only about what the server has given back. */
    private suspend fun verified(sent: OpenedVault.Ok, edits: List<EntryEdit>): UpdateOutcome {
        remember(sent)
        val stored = try {
            open()
        } catch (_: IOException) {
            return UpdateOutcome.NotVerified
        }
        return if (stored is OpenedVault.Ok && stored.holds(sent, edits)) UpdateOutcome.Saved(stored) else UpdateOutcome.NotVerified
    }

    private fun commitOf(current: Manifest, edits: List<EntryEdit>): VaultCommit = current.after(edits).let { next ->
        VaultCommit(current.revision, toBase64url(sealManifest(vaultKey, vaultId, next)), edits.map { changeOf(next, it) })
    }

    private fun changeOf(next: Manifest, edit: EntryEdit): EntryChange = when (edit) {
        is EntryEdit.Remove -> EntryChange.Remove(edit.entryId)
        is EntryEdit.Put -> next.entries.getValue(edit.entryId).let { version ->
            val place = EntryPlace(vaultId, edit.entryId, version)
            EntryChange.Put(edit.entryId, version, toBase64url(sealEntry(vaultKey, place, encodeEntry(edit.entry))))
        }
    }
}
