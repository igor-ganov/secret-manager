package com.undeadliner.secret.crypto

/** Where a sealed row belongs; opening it anywhere else fails. */
data class EntryPlace(val vaultId: String, val entryId: String, val version: Long)

private fun contextOf(place: EntryPlace): ByteArray =
    bindContext("vault/entry/v1", place.vaultId, place.entryId, place.version)

fun sealEntry(key: VaultKey, place: EntryPlace, body: ByteArray): ByteArray = encryptBytes(key, contextOf(place), pad(body))

fun openEntry(key: VaultKey, place: EntryPlace, sealed: ByteArray): ByteArray? =
    decryptBytes(key, contextOf(place), sealed)?.let(::unpad)
