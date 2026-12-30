package com.undeadliner.secret.approval

import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.ConnectClaim
import com.undeadliner.secret.crypto.LinkPlace
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.linkKeyOf
import com.undeadliner.secret.crypto.sealAnswer
import com.undeadliner.secret.crypto.terminalKeyOf
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.wrapMetLink
import com.undeadliner.secret.signin.AgentCode
import com.undeadliner.secret.vault.NotTheOwner
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.Plan
import com.undeadliner.secret.vault.SignInNeeded
import com.undeadliner.secret.vault.UpdateOutcome
import com.undeadliner.secret.vault.VaultEntry
import com.undeadliner.secret.vault.VaultHttpError
import java.io.IOException

/** What the owner is asked to confirm; the words of the fingerprint question depend on it. */
enum class Confirming { Grant, GrantNames, Save, Connect, Disconnect }

/** What answering needs from the phone and the vault. */
interface ApprovingPhone {
    /**
     * A new fingerprint or screen lock; only an unlock on the way to a request may stand for one of them (AP-3.4). [about] is shown in the question:
     * who gets what. It is asked in the coroutine of the screen, so leaving the screen takes the question away.
     */
    suspend fun confirm(what: Confirming, about: String): Boolean

    /** The owner lets a program on [computer], as he named it, in at the identity provider; the passkey there is the finger (AP-6.3). */
    suspend fun codeFor(action: Action.SignIn, computer: String): AgentCode

    /** Opens the provider's page for one link and ends when the owner is back from it; `false` when there is no browser (AP-7.3). */
    suspend fun openLinkPage(request: String): Boolean

    /** What the provider says about the request now, `null` when it does not know it. */
    suspend fun linkWish(request: String): LinkWish?

    /** What was confirmed, one after another. It goes on when the screen is gone. */
    suspend fun alone(work: suspend () -> AnswerOutcome): AnswerOutcome

    /** The vault's own way of saving (VA-4). */
    suspend fun save(plan: (List<OpenedEntry>) -> Plan): UpdateOutcome

    suspend fun remember(answered: Answered)
    suspend fun recorded(id: String): Answered?
    suspend fun forget(id: String)

    /** The phone says nothing about the terminal from this computer for a while: the owner has just refused (AP-9.9). */
    suspend fun quieten(clientId: String)

    /** A computer the owner has let in on this phone. */
    suspend fun rememberComputer(computer: ConnectClaim)
}

sealed interface AnswerOutcome {
    data object Done : AnswerOutcome
    data object OwnerRefused : AnswerOutcome

    /** Answered already, taken back by the computer, or older than a day. */
    data object Ended : AnswerOutcome

    /** An entry is not any more what the owner has seen. */
    data object Changed : AnswerOutcome

    /** The computer's key is not a key. */
    data object BadKey : AnswerOutcome
    data class NotSaved(val why: UpdateOutcome) : AnswerOutcome

    /** There is no code, so nothing was sent. */
    data class NotSignedIn(val why: AgentCode) : AnswerOutcome
}

/** Gives, refuses and connects. Nothing leaves the phone before the owner has confirmed it; refusing needs no finger. */
class Approver(
    private val transport: ApprovalTransport,
    private val phone: ApprovingPhone,
    private val vaultKey: VaultKey,
    private val vaultId: String,
    private val now: () -> Long,
) {
    suspend fun giveEntries(question: Waiting.Question, names: List<String>, choices: List<Choice>, seen: List<OpenedEntry>): AnswerOutcome =
        confirmed(Confirming.Grant, aboutOf(question.label, namesOf(itemsOf(names, choices, seen)))) {
            withFresh { entries -> if (choices.areSame(seen, entries)) giveItems(question, fitted(itemsOf(names, choices, entries))) else AnswerOutcome.Changed }
        }

    private suspend fun giveItems(question: Waiting.Question, answer: Answer.Read): AnswerOutcome {
        val given = namesOf(answer.items)
        val withheld = answer.items.filterNot { it is ReadItem.Given }.map(ReadItem::asked)
        return send(question, answer, recordOf(question).copy(given = given, refused = withheld, isGranted = true))
    }

    /** Another device may have changed an entry since the list was loaded: an old password would be given as the current one. */
    private suspend fun withFresh(work: suspend (List<OpenedEntry>) -> AnswerOutcome): AnswerOutcome =
        when (val loaded = phone.save { Plan.Change(emptyList()) }) {
            is UpdateOutcome.Saved -> work(loaded.vault.entries)
            else -> AnswerOutcome.NotSaved(loaded)
        }

    suspend fun giveNames(question: Waiting.Question): AnswerOutcome = confirmed(Confirming.GrantNames, shown(question.label)) {
        withFresh { send(question, Answer.Names(it), recordOf(question).copy(isGranted = true)) }
    }

    /** Saved first and answered after. When the answer is lost, a second press saves nothing new and answers again. */
    suspend fun save(question: Waiting.Question, entryId: String, shown: VaultEntry?, wanted: VaultEntry): AnswerOutcome =
        confirmed(Confirming.Save, aboutOf(question.label, listOf(wanted.name))) {
            when (val outcome = phone.save(planAskedSave(entryId, shown, wanted))) {
                is UpdateOutcome.Saved -> send(question, Answer.Saved(wanted.name), recordOf(question).copy(given = listOf(wanted.name), isGranted = true))
                else -> AnswerOutcome.NotSaved(outcome)
            }
        }

    /**
     * [chosen] is what the owner left of the request (AP-6.9, AP-6.11). The code goes to the computer that asked and nowhere else, not
     * into the history either (AP-6.4).
     */
    suspend fun signIn(question: Waiting.Question, chosen: Action.SignIn): AnswerOutcome = when (val got = phone.codeFor(chosen, question.label)) {
        is AgentCode.Given -> phone.alone { send(question, Answer.SignedIn(got.code), signedIn(question, chosen)) }
        else -> AnswerOutcome.NotSignedIn(got)
    }

    /**
     * [seen] is what the page showed. The provider makes and shows the link; the computer hears that it was made, and only when the
     * provider says so (AP-7.4). A link that is there already is told without a new one, which would cancel it: the application may have
     * locked while the owner was sending it. When he went for [isAnother] and came back without one, the earlier one is no answer.
     */
    suspend fun memberLink(question: Waiting.Question, request: String, seen: LinkWish, isAnother: Boolean = false): AnswerOutcome {
        val opens = seen.canMake && (isAnother || !seen.isMade)
        if (opens && !phone.openLinkPage(request)) return AnswerOutcome.NotSignedIn(AgentCode.NoBrowser)
        val now = phone.linkWish(request) ?: return AnswerOutcome.Ended
        val record = recordOf(question).copy(given = listOf(now.member, now.app), isGranted = true)
        val isNew = !opens || now.made != seen.made
        return if (now.isMade && isNew) phone.alone { send(question, Answer.LinkMade, record) } else AnswerOutcome.OwnerRefused
    }

    private fun signedIn(question: Waiting.Question, chosen: Action.SignIn): Answered {
        val asked = question.ask.action as? Action.SignIn ?: chosen
        return recordOf(question).copy(
            given = chosen.services,
            refused = asked.services - chosen.services.toSet(),
            permissions = chosen.permissions,
            refusedPermissions = asked.permissions - chosen.permissions.toSet(),
            hours = chosen.hours,
            isGranted = true,
        )
    }

    suspend fun refuse(waiting: Waiting): AnswerOutcome = when (waiting) {
        is Waiting.NewComputer -> turnAway(waiting.id, waiting.label)
        is Waiting.Question -> phone.alone {
            if (waiting.isTerminal) phone.quieten(waiting.clientId)
            send(waiting, Answer.Refused, recordOf(waiting).copy(refused = namesIn(waiting.ask), refusedPermissions = permissionsIn(waiting.ask)))
        }
        is Waiting.Unreadable -> phone.alone { send(waiting.id, waiting.clientId, waiting.label, waiting.sealed, Answer.Refused, Answered(waiting.id, now(), waiting.label, Deed.Unreadable), waiting.isTerminal) }
    }

    /** Wrapped with the pair and the transcript of the meeting: it opens only for the computer that shows the same code. */
    suspend fun connect(computer: MetComputer): AnswerOutcome = confirmed(Confirming.Connect, shown(computer.claim.label)) {
        val client = computer.claim
        val linkKey = linkKeyOf(vaultKey, LinkPlace(vaultId, client.clientId, client.label))
        val wrapped = fromBase64url(client.publicKey)?.let { wrapMetLink(computer.link, computer.own.pair, it, linkKey) }
        linkKey.wipe()
        when (wrapped) {
            null -> AnswerOutcome.BadKey
            else -> {
                phone.rememberComputer(client)
                done(Answered(client.clientId, now(), client.label, Deed.Connect, isGranted = true)) { transport.link(client.clientId, toBase64url(wrapped)) }
            }
        }
    }

    suspend fun turnAway(clientId: String, label: String): AnswerOutcome =
        phone.alone { done(Answered(clientId, now(), label, Deed.Connect)) { transport.disconnect(clientId) } }

    suspend fun disconnect(computer: Computer): AnswerOutcome = confirmed(Confirming.Disconnect, shown(computer.label)) { ended(transport.disconnect(computer.clientId)) }

    /** Another device's copy of the vault key. The caller offers neither this phone's own nor the recovery key. */
    suspend fun removeKey(keyId: String, label: String): AnswerOutcome = confirmed(Confirming.Disconnect, shown(label)) { ended(transport.removeKey(keyId)) }

    private suspend fun confirmed(what: Confirming, about: String, work: suspend () -> AnswerOutcome): AnswerOutcome =
        if (phone.confirm(what, about)) phone.alone(work) else AnswerOutcome.OwnerRefused

    private suspend fun send(question: Waiting.Question, answer: Answer, record: Answered): AnswerOutcome =
        send(question.id, question.clientId, question.label, question.sealed, answer, record, question.isTerminal)

    private suspend fun send(id: String, clientId: String, label: String, sealed: String, answer: Answer, record: Answered, isTerminal: Boolean): AnswerOutcome {
        val linkKey = linkKeyOf(vaultKey, LinkPlace(vaultId, clientId, label))
        val asked = fromBase64url(sealed) ?: ByteArray(0)
        val body = sealAnswer(if (isTerminal) terminalKeyOf(linkKey) else linkKey, AskPlace(vaultId, clientId, id), asked, encodeAnswer(answer))
        linkKey.wipe()
        return done(record) { transport.answer(id, toBase64url(body)) }
    }

    /**
     * What may have left the phone is in the history before it is sent: the connection may break, or the application lock, before
     * anybody knows whether it has arrived. It goes out of the history only when the server has said no.
     */
    private suspend fun done(record: Answered, deliver: suspend () -> Boolean): AnswerOutcome {
        val before = phone.recorded(record.id)
        if (record.isGranted) phone.remember(record.copy(isUnsure = true))
        val isTaken = try {
            deliver()
        } catch (error: IOException) {
            if (error.isRefusal()) restore(record.id, before)
            throw error
        }
        if (isTaken) phone.remember(record) else restore(record.id, before)
        return ended(isTaken)
    }

    private suspend fun restore(id: String, before: Answered?): Unit = if (before == null) phone.forget(id) else phone.remember(before)

    private fun ended(isTaken: Boolean): AnswerOutcome = if (isTaken) AnswerOutcome.Done else AnswerOutcome.Ended

    private fun recordOf(question: Waiting.Question): Answered =
        Answered(question.id, now(), question.label, deedOf(question.ask), question.ask.program, question.ask.reason)
}

/** The server, or this phone before it, has said no; after anything else the answer may have arrived. */
private fun IOException.isRefusal(): Boolean = when (this) {
    is SignInNeeded, is NotTheOwner, is NameInUse, is TooManyComputers, is NoRoomForAnswer -> true
    is VaultHttpError -> status < SERVER_ERROR
    else -> false
}

private const val SERVER_ERROR = 500

private fun namesOf(items: List<ReadItem>): List<String> = items.filterIsInstance<ReadItem.Given>().map { it.entry.name }

private fun aboutOf(label: String, names: List<String>): String = shown(label) + ": " + names.joinToString { shown(it) }

/** The value may be newer, that is what the computer needs. Everything the owner could see has to be the same. */
private fun List<Choice>.areSame(seen: List<OpenedEntry>, now: List<OpenedEntry>): Boolean = filterIsInstance<Choice.Give>().all { choice ->
    val old = seen.find { it.entryId == choice.entryId }?.entry
    old != null && now.find { it.entryId == choice.entryId }?.entry?.copy(value = old.value) == old
}

private fun deedOf(ask: Ask): Deed = when (ask.action) {
    is Action.Read -> Deed.Read
    Action.ListNames -> Deed.ListNames
    is Action.Save, is Action.SaveUnfit -> Deed.Save
    is Action.SignIn, is Action.SignInUnfit -> Deed.SignIn
    is Action.MemberLink -> Deed.MemberLink
    is Action.Terminal -> Deed.Terminal
    Action.Unknown -> Deed.Unreadable
}

private fun namesIn(ask: Ask): List<String> = when (val action = ask.action) {
    is Action.Read -> action.names
    Action.ListNames -> emptyList()
    is Action.Save -> listOf(action.entry.name)
    is Action.SaveUnfit -> listOf(action.name)
    is Action.SignIn -> action.services
    is Action.SignInUnfit -> action.services
    is Action.MemberLink, is Action.Terminal, Action.Unknown -> emptyList()
}

private fun permissionsIn(ask: Ask): List<String> = when (val action = ask.action) {
    is Action.SignIn -> action.permissions
    is Action.SignInUnfit -> action.unknown
    else -> emptyList()
}
