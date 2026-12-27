package com.undeadliner.secret.pairing

import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.fromBase64url

/** What the computer shows once. The secret opens the vault key, so it is kept in memory only and never printed. */
class PairingCode(val vaultId: String, val pairId: String, val secret: ByteArray, val revision: Long)

private const val START = "https://secret.undeadliner.com/pair#"
private const val ID = """[\w-]"""
private val CODE = Regex("""v1\.($ID{16,64})\.($ID{1,64})\.($ID{43})\.(\d{1,16})""")

/** `null` for any other text. */
fun parsePairingCode(text: String): PairingCode? = text.trim()
    .takeIf { it.startsWith(START) }
    ?.let { CODE.matchEntire(it.removePrefix(START)) }
    ?.destructured
    ?.let { (vaultId, pairId, secret, revision) ->
        fromBase64url(secret)?.takeIf { it.size == VaultKey.SIZE }?.let { PairingCode(vaultId, pairId, it, revision.toLong()) }
    }
