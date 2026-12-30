package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.crypto.AppSigner
import com.undeadliner.secret.crypto.Sealer
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.oneTimePair
import com.undeadliner.secret.crypto.pointOf
import com.undeadliner.secret.crypto.rawSignatureOf
import com.undeadliner.secret.crypto.sealerOf
import java.security.Signature

const val PAGE: String = "https://dash.example/terminal/connect"
val SECRET: ByteArray = ByteArray(32) { it.toByte() }

class MemoryKeys : TerminalKeys {
    val kept: MutableMap<String, Sealer> = mutableMapOf()
    override fun keep(clientId: String, key: VaultKey) {
        /* The caller wipes its own. */
        kept[clientId] = sealerOf(key.use { VaultKey(it) })
    }

    override fun find(clientId: String): Sealer? = kept[clientId]
    override fun forget(clientId: String) {
        kept -= clientId
    }
}

class InMemory(var memory: TerminalMemory = TerminalMemory()) : MemoryFile {
    override suspend fun get(): TerminalMemory = memory
    override suspend fun set(memory: TerminalMemory) {
        this.memory = memory
    }
}

class SoftwareSigner : AppSigner {
    private val pair = oneTimePair()
    override val publicKey: ByteArray = pointOf(pair.public)
    override fun sign(body: ByteArray): ByteArray = rawSignatureOf(Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(body); sign() })
    fun isFrom(body: ByteArray, signature: ByteArray): Boolean = Signature.getInstance("SHA256withECDSAinP1363Format").run { initVerify(pair.public); update(body); verify(signature) }
}

fun visitTo(question: Waiting.Question, port: Int = 40_000, signer: AppSigner = SoftwareSigner(), now: () -> Long): TerminalVisit =
    TerminalVisit(question, question.ask.action as Action.Terminal, PAGE, port, signer, now, SECRET)
