package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.Answer
import com.undeadliner.secret.approval.Answered
import com.undeadliner.secret.approval.ApprovalTransport
import com.undeadliner.secret.approval.Deed
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.encodeAnswer
import com.undeadliner.secret.approval.isCurrent
import com.undeadliner.secret.approval.with
import com.undeadliner.secret.crypto.AskPlace
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.sealAnswer
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.vault.StoredKey

/** How a visit to the page has ended. */
sealed interface Visited {
    data class Answered(val answer: PageAnswer) : Visited

    /** The owner came back without an answer. */
    data object Closed : Visited
    data object TimedOut : Visited
    data object NoBrowser : Visited
}

/** What connecting needs from the phone. */
interface TerminalPhone {
    /** The other devices that hold the vault key, as the server shows them now. `null` when it shows no vault. */
    suspend fun keyHolders(): List<StoredKey>?

    /** Opens the page and waits for its answer. [make] builds the visit once the port is known. */
    suspend fun visit(make: (port: Int) -> TerminalVisit): Visited
}

sealed interface TerminalOutcome {
    data object Done : TerminalOutcome
    data object Refused : TerminalOutcome

    /** Answered already, taken back, or older than a day. */
    data object Ended : TerminalOutcome

    /** The server shows no vault, so nobody can say who holds its key. */
    data object NoVault : TerminalOutcome
    data class KeyHeld(val holders: List<StoredKey>) : TerminalOutcome
    data class NotAnswered(val why: Visited) : TerminalOutcome
}

/** Carries a computer's request to the terminal's page and the page's answer back to the computer. The vault stays locked (AP-9.5). */
class TerminalConnector(
    private val transport: ApprovalTransport,
    private val memories: TerminalMemories,
    private val keys: TerminalKeys,
    private val phone: TerminalPhone,
    private val vaultId: String,
    private val now: () -> Long,
    private val visitOf: (Waiting.Question, Action.Terminal, port: Int) -> TerminalVisit,
) {
    suspend fun connect(question: Waiting.Question): TerminalOutcome {
        val action = question.ask.action as? Action.Terminal
        return if (action == null || !question.isConfirmedHere || !isOpen(question)) TerminalOutcome.Ended else ask(question, action)
    }

    /** What was on the screen may have been answered or have grown old since (AP-9.7). */
    private suspend fun isOpen(question: Waiting.Question): Boolean =
        question.ask.isCurrent(now()) && memories.get().answered.none { it.id == question.id } && transport.asks().any { it.requestId == question.id }

    private suspend fun ask(question: Waiting.Question, action: Action.Terminal): TerminalOutcome {
        val held = phone.keyHolders() ?: return TerminalOutcome.NoVault
        val holders = inTheWay(action, held)
        if (holders.isNotEmpty()) return TerminalOutcome.KeyHeld(holders)
        return when (val visited = phone.visit { port -> visitOf(question, action, port) }) {
            is Visited.Answered -> when (val answer = visited.answer) {
                is PageAnswer.Owner -> send(question, Answer.Terminal(answer.account, answer.device, answer.key))
                PageAnswer.Refused -> refuse(question)
            }
            else -> TerminalOutcome.NotAnswered(visited)
        }
    }

    suspend fun refuse(question: Waiting.Question): TerminalOutcome {
        memories.change { it.copy(refusedAt = it.refusedAt + (question.clientId to now())) }
        return send(question, Answer.Refused)
    }

    private suspend fun send(question: Waiting.Question, answer: Answer): TerminalOutcome {
        val key = keys.find(question.clientId) ?: return TerminalOutcome.Ended
        val body = sealAnswer(key, AskPlace(vaultId, question.clientId, question.id), fromBase64url(question.sealed) ?: ByteArray(0), encodeAnswer(answer))
        if (!transport.answer(question.id, toBase64url(body))) return TerminalOutcome.Ended
        val isGranted = answer is Answer.Terminal
        val record = question.run { Answered(id, now(), label, Deed.Terminal, ask.program, ask.reason, isGranted = isGranted) }
        memories.change { it.copy(answered = it.answered.with(record)) }
        return if (isGranted) TerminalOutcome.Done else TerminalOutcome.Refused
    }
}
