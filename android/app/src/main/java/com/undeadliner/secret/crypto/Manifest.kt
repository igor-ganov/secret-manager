package com.undeadliner.secret.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Which version of every entry is current, sealed by the client. */
@Serializable
data class Manifest(val revision: Long, val entries: Map<String, Long>)

sealed interface OpenedManifest {
    data class Ok(val manifest: Manifest) : OpenedManifest
    data object RolledBack : OpenedManifest
    data object Unreadable : OpenedManifest
}

private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

private fun contextOf(vaultId: String): ByteArray = bindContext("vault/manifest/v1", vaultId)

private fun countOf(value: JsonElement?): Long? =
    (value as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull?.takeIf { it in 0..MAX_SAFE_INTEGER }

private fun countsOf(value: JsonElement?): Map<String, Long>? = (value as? JsonObject)?.let { counts ->
    counts.mapNotNull { (id, count) -> countOf(count)?.let { id to it } }.toMap().takeIf { it.size == counts.size }
}

private fun parse(body: ByteArray): Manifest? = try {
    (Json.parseToJsonElement(body.decodeToString()) as? JsonObject)?.let { list ->
        countOf(list["revision"])?.let { revision -> countsOf(list["entries"])?.let { Manifest(revision, it) } }
    }
} catch (_: SerializationException) {
    null
}

fun sealManifest(key: VaultKey, vaultId: String, manifest: Manifest): ByteArray =
    encryptBytes(key, contextOf(vaultId), pad(Json.encodeToString(manifest).encodeToByteArray()))

/** [lastSeen] is the highest revision this phone has met; an older state is a mistake or an attack, never usable. */
fun openManifest(key: VaultKey, vaultId: String, sealed: ByteArray, lastSeen: Long): OpenedManifest {
    val manifest = decryptBytes(key, contextOf(vaultId), sealed)?.let(::unpad)?.let(::parse)
    return when {
        manifest == null -> OpenedManifest.Unreadable
        manifest.revision < lastSeen -> OpenedManifest.RolledBack
        else -> OpenedManifest.Ok(manifest)
    }
}
