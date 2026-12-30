package com.undeadliner.secret.app

import com.undeadliner.secret.BuildConfig
import com.undeadliner.secret.approval.Confirming
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.device.TerminalKeystore
import com.undeadliner.secret.device.TerminalSigner
import com.undeadliner.secret.terminal.TerminalConnector
import com.undeadliner.secret.terminal.TerminalLook
import com.undeadliner.secret.terminal.TerminalOutcome
import com.undeadliner.secret.terminal.TerminalPhone
import com.undeadliner.secret.terminal.TerminalVisit
import com.undeadliner.secret.terminal.Visited
import com.undeadliner.secret.terminal.lookOf
import com.undeadliner.secret.vault.StoredKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the owner sees on the way to the terminal's page and back. */
sealed interface TerminalState {
    data object Looking : TerminalState

    /** The page is above the application. */
    data class AtPage(val question: Waiting.Question) : TerminalState

    /** Something to press: several computers wait, or the page was left without an answer. */
    data class Choose(val questions: List<Waiting.Question>, val notice: Notice? = null) : TerminalState

    /** Other devices hold the vault key and have to be disconnected first (AP-9.8). */
    data class KeyHeld(val question: Waiting.Question, val holders: List<StoredKey>, val notice: Notice? = null, val isBusy: Boolean = false) : TerminalState
    data class Done(val label: String) : TerminalState
    data class Refused(val label: String) : TerminalState
    data class Failed(val notice: Notice) : TerminalState

    /** Its key is not on this phone, also after the vault was opened. */
    data class NotLetInHere(val label: String) : TerminalState

    /** The computer has taken its request back, or it grew old. */
    data object Nothing : TerminalState
}

/** What the desk needs from the application around it. */
interface TerminalHost {
    /** Does the work with a sign-in; what went wrong with the sign-in is a [Attempt.Failed]. */
    suspend fun <T> online(work: suspend () -> T): Attempt<T>

    /** Lets the owner open the vault, which makes the keys that are missing; `false` when he does not. */
    suspend fun openVault(): Boolean

    /** Ends when the owner is back in the application and no answer has come. */
    suspend fun cameBack()

    /** The page is over: the application comes to the front. */
    fun afterPage()
}

/** A computer wants into the terminal: one press leads to the page, without the vault (AP-9.5). */
class TerminalDesk(private val graph: Graph, private val scope: CoroutineScope, private val host: TerminalHost) {
    private val current = MutableStateFlow<TerminalState?>(null)
    private var working: Job? = null

    /** `null` when there is nothing of this kind to show. */
    val state: StateFlow<TerminalState?> = current.asStateFlow()

    /** The owner has pressed the notification. */
    fun call(): Unit = work {
        current.value = TerminalState.Looking
        graph.notice.clearTerminal()
        when (val found = look()) {
            is Attempt.Failed -> current.value = TerminalState.Failed(found.notice)
            is Attempt.Done -> if (needsVault(found.value)) afterVault() else follow(found.value)
        }
    }

    /** He has chosen one of several, or presses again after the page was left. */
    fun connect(question: Waiting.Question): Unit = work { go(question) }

    fun refuse(question: Waiting.Question): Unit = work { settle(question, host.online { withConnector { refuse(question) } }) }

    /** Another device that holds the vault key; then straight on to the page. */
    fun disconnect(device: StoredKey): Unit = work {
        val held = current.value as? TerminalState.KeyHeld ?: return@work
        current.value = held.copy(notice = null, isBusy = true)
        val isOwner = graph.front.askOwner(Confirming.Disconnect, shown(device.label))
        val removed = if (isOwner) host.online { graph.approvals.removeKey(device.keyId) } else Attempt.Failed(Notice.NotConfirmed)
        when (removed) {
            is Attempt.Failed -> current.value = held.copy(notice = removed.notice)
            is Attempt.Done -> go(held.question)
        }
    }

    fun close() {
        working?.cancel()
        current.value = null
    }

    private fun work(work: suspend () -> Unit) {
        working?.cancel()
        working = scope.launch { work() }
    }

    private suspend fun look(): Attempt<TerminalLook> = host.online {
        withContext(Dispatchers.Default) {
            val vaultId = graph.files.device()?.vaultId.orEmpty()
            lookOf(graph.approvals.clients().clients, graph.approvals.asks(), graph.terminals.get(), TerminalKeystore, vaultId, System.currentTimeMillis())
        }
    }

    private fun needsVault(look: TerminalLook): Boolean = look.requests.isEmpty() && look.unknown.isNotEmpty()

    /** The request came before this version has seen the open vault: one finger more, and no word about an error (AP-9.10). */
    private suspend fun afterVault() {
        current.value = null
        if (!host.openVault()) return
        current.value = TerminalState.Looking
        when (val found = look()) {
            is Attempt.Failed -> current.value = TerminalState.Failed(found.notice)
            is Attempt.Done -> follow(found.value)
        }
    }

    private suspend fun follow(look: TerminalLook) {
        val only = look.requests.singleOrNull()
        when {
            only != null -> go(only)
            look.requests.isNotEmpty() -> current.value = TerminalState.Choose(look.requests)
            look.unknown.isNotEmpty() -> current.value = TerminalState.NotLetInHere(look.unknown.first())
            else -> current.value = TerminalState.Nothing
        }
    }

    private suspend fun go(question: Waiting.Question) {
        current.value = TerminalState.AtPage(question)
        val outcome = try {
            host.online { withConnector { connect(question) } }
        } finally {
            host.afterPage()
        }
        settle(question, outcome)
    }

    private suspend fun withConnector(work: suspend TerminalConnector.() -> TerminalOutcome): TerminalOutcome {
        val device = graph.files.device() ?: throw DeviceKeyLost()
        val phone = object : TerminalPhone {
            override suspend fun keyHolders(): List<StoredKey>? = graph.transport.load()?.devicesBeside(device)
            override suspend fun visit(make: (port: Int) -> TerminalVisit): Visited = graph.terminalPage.visit(make, host::cameBack)
        }
        val connector = TerminalConnector(graph.approvals, graph.terminals, TerminalKeystore, phone, device.vaultId, System::currentTimeMillis) { question, action, port ->
            TerminalVisit(question, action, BuildConfig.TERMINAL, port, TerminalSigner, System::currentTimeMillis)
        }
        return withContext(Dispatchers.Default) { connector.work() }
    }

    private fun settle(question: Waiting.Question, outcome: Attempt<TerminalOutcome>) {
        current.value = when (outcome) {
            is Attempt.Failed -> TerminalState.Choose(listOf(question), outcome.notice)
            is Attempt.Done -> stateOf(question, outcome.value)
        }
    }
}

private fun stateOf(question: Waiting.Question, outcome: TerminalOutcome): TerminalState = when (outcome) {
    TerminalOutcome.Done -> TerminalState.Done(question.label)
    TerminalOutcome.Refused -> TerminalState.Refused(question.label)
    TerminalOutcome.Ended -> TerminalState.Nothing
    TerminalOutcome.NoVault -> TerminalState.Choose(listOf(question), Notice.NoVault)
    is TerminalOutcome.KeyHeld -> TerminalState.KeyHeld(question, outcome.holders)
    is TerminalOutcome.NotAnswered -> TerminalState.Choose(listOf(question), noticeOf(outcome.why))
}

/** The owner's own way back is no trouble. */
private fun noticeOf(why: Visited): Notice? = when (why) {
    Visited.NoBrowser -> Notice.NoBrowser
    Visited.TimedOut -> Notice.TerminalTimedOut
    is Visited.Answered, Visited.Closed -> null
}
