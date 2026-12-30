package com.undeadliner.secret.app

import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.AnswerOutcome
import com.undeadliner.secret.approval.Answered
import com.undeadliner.secret.approval.Approver
import com.undeadliner.secret.approval.ApprovingPhone
import com.undeadliner.secret.approval.Computer
import com.undeadliner.secret.approval.Confirming
import com.undeadliner.secret.approval.InboxReader
import com.undeadliner.secret.approval.LinkWish
import com.undeadliner.secret.approval.MeetingLook
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.confirmationOf
import com.undeadliner.secret.approval.holds
import com.undeadliner.secret.approval.meetingLooks
import com.undeadliner.secret.approval.openHistory
import com.undeadliner.secret.approval.sealHistory
import com.undeadliner.secret.approval.with
import com.undeadliner.secret.crypto.ConnectClaim
import com.undeadliner.secret.device.TerminalKeystore
import com.undeadliner.secret.signin.AgentCode
import com.undeadliner.secret.terminal.renewKeys
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.Plan
import com.undeadliner.secret.vault.UpdateOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What waits for the owner, who may ask, and what was answered. [notice] says why the list may be old. */
data class Inbox(
    val waiting: List<Waiting> = emptyList(),
    val computers: List<Computer> = emptyList(),
    val history: List<Answered> = emptyList(),
    val notice: Notice? = null,
    /** The server has answered at least once since the unlock. */
    val isLoaded: Boolean = false,
) {
    val toAnswer: Int get() = waiting.size
    val newestFirst: List<Waiting> get() = waiting.sortedByDescending(Waiting::since)

    /** The one thing that waits: it is opened without a stop at the list. */
    val only: Waiting? get() = waiting.singleOrNull()
}

/** Asks the owner; an unlock a moment ago may be the answer. */
typealias AskOwner = suspend (what: Confirming, about: String) -> Boolean

/** Opens the sign-in page and comes back with its answer. */
typealias LetIn = suspend (action: Action.SignIn, computer: String) -> AgentCode

/** Opens a page of the provider and comes back when the owner does; `false` when there is no browser. */
typealias ShowPage = suspend (url: String) -> Boolean

typealias SaveEntries = suspend ((List<OpenedEntry>) -> Plan) -> UpdateOutcome

/** The requests of one unlocked vault; it ends with the lock. */
class RequestDesk(
    private val graph: Graph,
    private val session: OpenSession,
    private val scope: CoroutineScope,
    private val askOwner: AskOwner,
    private val letIn: LetIn,
    private val showPage: ShowPage,
    private val saveEntries: SaveEntries,
) {
    private val vaultId = session.device.vaultId
    private val reader = InboxReader(session.vaultKey, vaultId, System::currentTimeMillis)
    private val current = MutableStateFlow(Inbox())

    /** One look at the server or one answer at a time, so that an old list cannot bring back what was just answered. */
    private val oneAtATime = Mutex()
    private var isHistoryRead = false

    val inbox: StateFlow<Inbox> = current.asStateFlow()

    private val phone = object : ApprovingPhone {
        override suspend fun confirm(what: Confirming, about: String): Boolean = withContext(Dispatchers.Main) { askOwner(what, about) }

        override suspend fun codeFor(action: Action.SignIn, computer: String): AgentCode = letIn(action, computer)

        override suspend fun openLinkPage(request: String): Boolean = showPage(graph.links.pageOf(request))

        override suspend fun linkWish(request: String): LinkWish? = graph.links.look(request)

        /** In the scope of the application: what was confirmed is not cut in the middle by leaving the screen. Nothing starts after the lock. */
        override suspend fun alone(work: suspend () -> AnswerOutcome): AnswerOutcome = scope.async(Dispatchers.Default) {
            oneAtATime.withLock {
                session.vaultKey.use { }
                history()
                work()
            }
        }.await()

        override suspend fun save(plan: (List<OpenedEntry>) -> Plan): UpdateOutcome = saveEntries(plan)
        override suspend fun recorded(id: String): Answered? = current.value.history.find { it.id == id }
        override suspend fun forget(id: String): Unit = keep(current.value.history.filterNot { it.id == id })
        override suspend fun remember(answered: Answered) {
            keep(current.value.history.with(answered))
            if (!answered.isUnsure) {
                current.update { inbox -> inbox.copy(waiting = inbox.waiting.filterNot { it.id == answered.id }) }
            }
        }

        private suspend fun keep(history: List<Answered>) {
            graph.files.saveHistory(sealHistory(session.vaultKey, vaultId, history))
            current.update { it.copy(history = history) }
        }

        override suspend fun quieten(clientId: String) {
            graph.terminals.change { it.copy(refusedAt = it.refusedAt + (clientId to System.currentTimeMillis())) }
        }

        override suspend fun rememberComputer(computer: ConnectClaim): Unit = graph.files.saveComputers(graph.files.computers() + confirmationOf(computer))
    }

    private val approver = Approver(graph.approvals, phone, session.vaultKey, vaultId, System::currentTimeMillis)

    /** `true` when something new waits. */
    suspend fun load(): Boolean = oneAtATime.withLock {
        val before = current.value.waiting.map(Waiting::id).toSet()
        when (val looked = attempt { withContext(Dispatchers.Default) { look() } }) {
            is Attempt.Failed -> current.update { it.copy(notice = looked.notice) }
            is Attempt.Done -> current.value = looked.value
        }
        current.value.waiting.any { it.id !in before }
    }

    private suspend fun look(): Inbox {
        val history = withTerminal(history())
        val clients = graph.approvals.clients().clients
        val confirmed = graph.files.computers()
        renewKeys(graph.terminals, TerminalKeystore, session.vaultKey, vaultId, clients.filter { it.isConnected && confirmed.holds(it) })
        val opened = reader.read(clients, graph.approvals.asks(), history.filterNot(Answered::isUnsure).map(Answered::id).toSet(), confirmed)
        return Inbox(opened.waiting, opened.computers, history, isLoaded = true)
    }

    /** What was answered while the vault was locked goes into its history now. */
    private suspend fun withTerminal(history: List<Answered>): List<Answered> {
        val fresh = graph.terminals.get().answered.filterNot { it in history }
        if (fresh.isEmpty()) return history
        return fresh.sortedBy(Answered::at).fold(history) { all, one -> all.with(one) }.also { all ->
            graph.files.saveHistory(sealHistory(session.vaultKey, vaultId, all))
            current.update { it.copy(history = all) }
        }
    }

    private suspend fun history(): List<Answered> {
        if (!isHistoryRead) {
            val kept = graph.files.history()?.let { openHistory(session.vaultKey, vaultId, it) }.orEmpty()
            isHistoryRead = true
            current.update { it.copy(history = kept) }
        }
        return current.value.history
    }

    /** The way to the code that both screens show, for one opening of the page. */
    fun meeting(computer: Waiting.NewComputer): Flow<MeetingLook> =
        meetingLooks(graph.approvals, vaultId, { approver.refuse(computer) }) { graph.meetings.open(computer.client) }.flowOn(Dispatchers.Default)

    /** Whose link a computer asks for: only the provider can say. */
    suspend fun linkWish(request: String): Attempt<LinkWish?> = attempt { graph.links.look(request) }

    /** `null` when it is done. The question to the owner belongs to the caller and goes away with it. */
    suspend fun act(work: suspend Approver.() -> AnswerOutcome): Notice? =
        when (val done = attempt { approver.work() }) {
            is Attempt.Failed -> done.notice
            is Attempt.Done -> noticeOf(done.value)
        }
}

private fun noticeOf(outcome: AnswerOutcome): Notice? = when (outcome) {
    AnswerOutcome.Done -> null
    AnswerOutcome.OwnerRefused -> Notice.NotConfirmed
    AnswerOutcome.Ended -> Notice.RequestEnded
    AnswerOutcome.Changed -> Notice.Changed
    AnswerOutcome.BadKey -> Notice.BadComputerKey
    is AnswerOutcome.NotSaved -> noticeOf(outcome.why) ?: Notice.NotSaved
    is AnswerOutcome.NotSignedIn -> noticeOf(outcome.why)
}

private fun noticeOf(why: AgentCode): Notice? = when (why) {
    is AgentCode.Given -> null
    AgentCode.Refused -> Notice.SignInRefused
    AgentCode.TimedOut -> Notice.SignInTimedOut
    AgentCode.Closed -> Notice.NotConfirmed
    AgentCode.NoBrowser -> Notice.NoBrowser
}
