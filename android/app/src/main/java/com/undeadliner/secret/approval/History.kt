package com.undeadliner.secret.approval

import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.bindContext
import com.undeadliner.secret.crypto.decryptBytes
import com.undeadliner.secret.crypto.encryptBytes
import com.undeadliner.secret.crypto.pad
import com.undeadliner.secret.crypto.unpad
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
enum class Deed { Read, ListNames, Save, Connect, Unreadable, SignIn, MemberLink, Terminal }

/** One answered request, without any value (AP-3.6). [given] and [refused] are names of entries, the services of a sign-in, or a link's member and application. */
@Serializable
data class Answered(
    val id: String,
    val at: Long,
    val computer: String,
    val deed: Deed,
    val program: String = "",
    val reason: String = "",
    val given: List<String> = emptyList(),
    val refused: List<String> = emptyList(),
    /** Rights of a sign-in beside its services, and how long it lasts. */
    val permissions: List<String> = emptyList(),
    val refusedPermissions: List<String> = emptyList(),
    val hours: Int = 0,
    val isGranted: Boolean = false,
    /** It was sent, and nobody knows whether it has arrived. The request may still be open. */
    val isUnsure: Boolean = false,
)

private const val SHOWN = 200

/* An ask is taken for 24 hours after it was made; its id is remembered for longer, so that it cannot come back. */
private const val REMEMBERED_MS = 26 * 60 * 60_000L

fun List<Answered>.with(answered: Answered): List<Answered> =
    (listOf(answered) + filterNot { it.id == answered.id }).filterIndexed { place, one -> place < SHOWN || answered.at - one.at < REMEMBERED_MS }

private fun contextOf(vaultId: String): ByteArray = bindContext("vault/phone-history/v1", vaultId)

/** It names entries and reasons, so it is readable only while the vault is open. It never leaves the phone. */
fun sealHistory(key: VaultKey, vaultId: String, history: List<Answered>): ByteArray =
    encryptBytes(key, contextOf(vaultId), pad(Json.encodeToString(history).encodeToByteArray()))

fun openHistory(key: VaultKey, vaultId: String, sealed: ByteArray): List<Answered> = try {
    decryptBytes(key, contextOf(vaultId), sealed)?.let(::unpad)?.let { Json.decodeFromString<List<Answered>>(it.decodeToString()) }.orEmpty()
} catch (_: SerializationException) {
    emptyList()
}
