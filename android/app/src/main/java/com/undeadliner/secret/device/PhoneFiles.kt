package com.undeadliner.secret.device

import android.content.Context
import android.util.AtomicFile
import com.undeadliner.secret.approval.OpeningCounts
import com.undeadliner.secret.pairing.ConnectedDevice
import com.undeadliner.secret.push.PushIdStore
import com.undeadliner.secret.signin.TokenStore
import com.undeadliner.secret.terminal.MemoryFile
import com.undeadliner.secret.terminal.TerminalMemory
import com.undeadliner.secret.vault.RemoteVault
import com.undeadliner.secret.vault.SeenRevision
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
private data class WrittenDevice(val vaultId: String, val keyId: String, val seen: Long)

/** The server's last answer that opened, sealed as it came, and when it came. */
@Serializable
data class KeptAnswer(val at: Long, val vault: RemoteVault)

/** What the phone remembers between runs, in the folder that no backup takes. */
class PhoneFiles(context: Context, private val now: () -> Long) {
    private val folder: File = context.noBackupFilesDir

    val tokens: TokenStore = object : TokenStore {
        override suspend fun get(): String? = read(SESSION)?.let(::openText)
        override suspend fun set(token: String?): Unit = if (token == null) remove(SESSION) else write(SESSION, sealText(token))
    }

    suspend fun device(): ConnectedDevice? = readJson<WrittenDevice>(DEVICE)?.run { ConnectedDevice(vaultId, keyId, seen) }

    suspend fun saveDevice(device: ConnectedDevice): Unit =
        writeJson(DEVICE, device.run { WrittenDevice(vaultId, keyId, seen) })

    suspend fun answer(): KeptAnswer? = readJson(ANSWER)

    suspend fun saveAnswer(vault: RemoteVault): Unit = writeJson(ANSWER, KeptAnswer(now(), vault))

    suspend fun forgetVault(): Unit = listOf(DEVICE, ANSWER, HISTORY, COMPUTERS, OPENINGS, TERMINAL).forEach { remove(it) }

    /** The answered requests, sealed by the vault key. */
    suspend fun history(): ByteArray? = read(HISTORY)

    suspend fun saveHistory(sealed: ByteArray): Unit = write(HISTORY, sealed)

    /** The ids and keys of the computers the owner has let in on this phone. */
    suspend fun computers(): Set<String> = readJson<Set<String>>(COMPUTERS).orEmpty()

    /** Read while the vault is locked, so it is sealed by this phone alone. */
    val terminal: MemoryFile = object : MemoryFile {
        override suspend fun get(): TerminalMemory = read(TERMINAL)?.let(::openText)?.let(::memoryOf) ?: TerminalMemory()
        override suspend fun set(memory: TerminalMemory): Unit = write(TERMINAL, sealText(json.encodeToString(memory)))
    }

    private fun memoryOf(text: String): TerminalMemory? = try {
        json.decodeFromString<TerminalMemory>(text)
    } catch (_: SerializationException) {
        null
    }

    suspend fun saveComputers(computers: Set<String>): Unit = writeJson(COMPUTERS, computers)

    val openings: OpeningCounts = object : OpeningCounts {
        override suspend fun get(): Map<String, Int> = readJson<Map<String, Int>>(OPENINGS).orEmpty()
        override suspend fun set(counts: Map<String, Int>): Unit = writeJson(OPENINGS, counts)
    }

    val pushIds: PushIdStore = object : PushIdStore {
        override suspend fun get(): String? = read(PUSH)?.decodeToString()
        override suspend fun set(pushId: String?): Unit = if (pushId == null) remove(PUSH) else write(PUSH, pushId.encodeToByteArray())
    }

    /** The request for access that a computer has not answered yet. */
    suspend fun pending(): String? = read(PENDING)?.decodeToString()

    suspend fun savePending(keyId: String): Unit = write(PENDING, keyId.encodeToByteArray())

    suspend fun forgetPending(): Unit = remove(PENDING)

    fun seenBy(device: ConnectedDevice): SeenRevision = object : SeenRevision {
        private var highest: Long = device.seen

        override suspend fun get(): Long = highest

        override suspend fun raise(revision: Long) {
            if (revision > highest) {
                highest = revision
                saveDevice(device.copy(seen = revision))
            }
        }
    }

    private fun file(name: String): AtomicFile = AtomicFile(File(folder, name))

    private suspend fun read(name: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            file(name).readFully()
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun write(name: String, bytes: ByteArray): Unit = withContext(Dispatchers.IO) {
        val file = file(name)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (error: IOException) {
            file.failWrite(stream)
            throw error
        }
    }

    private suspend fun remove(name: String): Unit = withContext(Dispatchers.IO) { file(name).delete() }

    private suspend inline fun <reified T> readJson(name: String): T? = read(name)?.let {
        try {
            json.decodeFromString<T>(it.decodeToString())
        } catch (_: SerializationException) {
            null
        }
    }

    private suspend inline fun <reified T> writeJson(name: String, value: T): Unit =
        write(name, json.encodeToString(value).encodeToByteArray())

    private companion object {
        const val DEVICE = "device.json"
        const val ANSWER = "answer.json"
        const val SESSION = "session"
        const val PENDING = "pending"
        const val HISTORY = "history"
        const val PUSH = "push"
        const val COMPUTERS = "computers.json"
        const val OPENINGS = "openings.json"
        const val TERMINAL = "terminal"
        val json = Json { ignoreUnknownKeys = true }
    }
}
