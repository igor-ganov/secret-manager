package com.undeadliner.secret.approval

import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.LinkWrapping
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.sealAnswer
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.wrapLinkKey
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.Plan
import com.undeadliner.secret.vault.UpdateOutcome
import com.undeadliner.secret.vault.VaultEntry

/** What the owner is asked to confirm; the words of the fingerprint question depend on it. */
enum class Confirming { Grant, Save, Connect, Disconnect }

/** What answering needs from the phone and the vault. */
interface ApprovingPhone {
    /** A new fingerprint or screen lock every time, however short ago the last one was (AP-3.4). */
    suspend fun confirm(what: Confirming): Boolean

    /** The vault's own way of saving (VA-4). */
    suspend fun save(plan: (List<OpenedEntry>) -> Plan): UpdateOutcome

    suspend fun remember(answered: Answered)

    /** A computer the owner has let in on this phone. */
    suspend fun rememberComputer(clientId: String)
}

sealed interface AnswerOutcome {
    data object Done : AnswerOutcome
    data object OwnerRefused : AnswerOutcome

    /** Answered already, taken back by the computer, or older than a day. */
    data object Ended : AnswerOutcome

    /** The computer's key is not a key. */
    data object BadKey : AnswerOutcome
    data class NotSaved(val why: UpdateOutcome) : AnswerOutcome
}

/** Gives, refuses and connects. Nothing leaves the phone before the owner has confirmed it; refusing needs no finger. */
class Approver(
    private val transport: ApprovalTransport,
    private val phone: ApprovingPhone,
    private val vaultKey: VaultKey,
    private val vaultId: String,
    private val now: () -> Long,
) {
    suspend fun giveEntries(question: Waiting.Question, items: List<ReadItem>): AnswerOutcome = confirmed(Confirming.Grant) {
        val answer = fitted(items)
        val given = answer.items.filterIsInstance<ReadItem.Given>().map { it.entry.name }
        val withheld = answer.items.filterNot { it is ReadItem.Given }.map(ReadItem::asked)
        send(question, answer, recordOf(question).copy(given = given, refused = withheld, isGranted = true))
    }

    suspend fun giveNames(question: Waiting.Question, entries: List<OpenedEntry>): AnswerOutcome = confirmed(Confirming.Grant) {
        send(question, Answer.Names(entries), recordOf(question).copy(isGranted = true))
    }

    /** Saved first and answered after. When the answer is lost, a second press saves nothing new and answers again. */
    suspend fun save(question: Waiting.Question, entryId: String, shown: VaultEntry?, wanted: VaultEntry): AnswerOutcome =
        confirmed(Confirming.Save) {
            when (val outcome = phone.save(planAskedSave(entryId, shown, wanted))) {
                is UpdateOutcome.Saved -> send(question, Answer.Saved(wanted.name), recordOf(question).copy(given = listOf(wanted.name), isGranted = true))
                else -> AnswerOutcome.NotSaved(outcome)
            }
        }

    suspend fun refuse(waiting: Waiting): AnswerOutcome = when (waiting) {
        is Waiting.NewComputer -> turnAway(waiting.id, waiting.label)
        is Waiting.Question -> send(waiting, Answer.Refused, recordOf(waiting).run { copy(refused = namesIn(waiting.ask)) })
        is Waiting.Unreadable -> send(waiting.id, waiting.clientId, waiting.label, waiting.sealed, Answer.Refused, Answered(waiting.id, now(), waiting.label, Deed.Unreadable))
    }

    /** The secret of its link goes into the wrapping, so the computer knows that the key comes from this phone. */
    suspend fun connect(computer: ProvenComputer): AnswerOutcome = confirmed(Confirming.Connect) {
        val client = computer.client
        val linkKey = linkKeyOf(vaultKey, LinkPlace(vaultId, client.clientId, client.label))
        val wrapped = fromBase64url(client.publicKey)?.let { wrapLinkKey(LinkWrapping(vaultId, client.clientId, computer.secret), it, linkKey) }
        linkKey.wipe()
        when (wrapped) {
            null -> AnswerOutcome.BadKey
            else -> {
                phone.rememberComputer(client.clientId)
                done(transport.link(client.clientId, toBase64url(wrapped)), Answered(client.clientId, now(), client.label, Deed.Connect, isGranted = true))
            }
        }
    }

    suspend fun turnAway(clientId: String, label: String): AnswerOutcome =
        done(transport.disconnect(clientId), Answered(clientId, now(), label, Deed.Connect))

    suspend fun disconnect(computer: Computer): AnswerOutcome = confirmed(Confirming.Disconnect) { ended(transport.disconnect(computer.clientId)) }

    /** Another device's copy of the vault key. The caller offers neither this phone's own nor the recovery key. */
    suspend fun removeKey(keyId: String): AnswerOutcome = confirmed(Confirming.Disconnect) { ended(transport.removeKey(keyId)) }

    private suspend fun confirmed(what: Confirming, work: suspend () -> AnswerOutcome): AnswerOutcome =
        if (phone.confirm(what)) work() else AnswerOutcome.OwnerRefused

    private suspend fun send(question: Waiting.Question, answer: Answer, record: Answered): AnswerOutcome =
        send(question.id, question.clientId, question.label, question.sealed, answer, record)

    private suspend fun send(id: String, clientId: String, label: String, sealed: String, answer: Answer, record: Answered): AnswerOutcome {
        val linkKey = linkKeyOf(vaultKey, LinkPlace(vaultId, clientId, label))
        val asked = fromBase64url(sealed) ?: ByteArray(0)
        val body = sealAnswer(linkKey, AskPlace(vaultId, clientId, id), asked, encodeAnswer(answer))
        linkKey.wipe()
        return done(transport.answer(id, toBase64url(body)), record)
    }

    /** Only what the server has taken goes into the history. */
    private suspend fun done(isTaken: Boolean, record: Answered): AnswerOutcome =
        ended(isTaken).also { if (isTaken) phone.remember(record) }

    private fun ended(isTaken: Boolean): AnswerOutcome = if (isTaken) AnswerOutcome.Done else AnswerOutcome.Ended

    private fun recordOf(question: Waiting.Question): Answered =
        Answered(question.id, now(), question.label, deedOf(question.ask), question.ask.program, question.ask.reason)
}

private fun deedOf(ask: Ask): Deed = when (ask.action) {
    is Action.Read -> Deed.Read
    Action.ListNames -> Deed.ListNames
    is Action.Save, is Action.SaveUnknown -> Deed.Save
}

private fun namesIn(ask: Ask): List<String> = when (val action = ask.action) {
    is Action.Read -> action.names
    Action.ListNames -> emptyList()
    is Action.Save -> listOf(action.entry.name)
    is Action.SaveUnknown -> listOf(action.name)
}
