package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.Answered
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

private const val QUIET_MS = 60 * 60_000L

/** What the phone has to know about the terminal while the vault is locked. [answered] waits here for the history, which only the open vault can read. */
@Serializable
data class TerminalMemory(
    val computers: List<KnownComputer> = emptyList(),
    val refusedAt: Map<String, Long> = emptyMap(),
    val answered: List<Answered> = emptyList(),
) {
    /** For an hour after the owner's no (AP-9.9). A clock set back does not make it longer. */
    fun isQuiet(clientId: String, now: Long): Boolean = refusedAt[clientId]?.let { now - it in 0 until QUIET_MS } ?: false
}

/** Where it is kept. */
interface MemoryFile {
    suspend fun get(): TerminalMemory
    suspend fun set(memory: TerminalMemory)
}

/** One change at a time: an answer and the look of the open vault may come together. */
class TerminalMemories(private val file: MemoryFile) {
    private val oneAtATime = Mutex()

    suspend fun get(): TerminalMemory = oneAtATime.withLock { file.get() }

    /** What was there before. */
    suspend fun change(next: (TerminalMemory) -> TerminalMemory): TerminalMemory = oneAtATime.withLock {
        file.get().also { before -> next(before).let { if (it != before) file.set(it) } }
    }
}
