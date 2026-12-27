package com.undeadliner.secret.pairing

import com.undeadliner.secret.crypto.DevicePair
import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.WrappingKind
import com.undeadliner.secret.crypto.WrappingSecret
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.unwrapForDevice
import com.undeadliner.secret.crypto.unwrapVaultKey
import com.undeadliner.secret.crypto.wrapForDevice
import com.undeadliner.secret.vault.KIND_DEVICE
import com.undeadliner.secret.vault.KIND_PAIRING
import com.undeadliner.secret.vault.KIND_RECOVERY
import com.undeadliner.secret.vault.OpenedVault
import com.undeadliner.secret.vault.Refusal
import com.undeadliner.secret.vault.RemoteVault
import com.undeadliner.secret.vault.StoredKey
import com.undeadliner.secret.vault.VaultTransport
import com.undeadliner.secret.vault.openRemoteVault
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

sealed interface WayIn {
    /** The code from the computer. */
    class Code(val code: PairingCode) : WayIn

    /** The recovery key from paper. */
    class Paper(val key: ByteArray) : WayIn
}

data class ConnectedDevice(val vaultId: String, val keyId: String, val seen: Long)

/** What connecting needs from the phone. */
interface PhoneKeys {
    suspend fun create(keyId: String): DevicePair

    /** The fingerprint or the screen lock; the new key works only right after it. */
    suspend fun askOwner(): Boolean

    /** [answer] is the server's answer the device has just opened. */
    suspend fun remember(device: ConnectedDevice, answer: RemoteVault)
    suspend fun forget(keyId: String)
}

sealed interface ConnectFailure {
    /** The server has no such pairing any more. */
    data object CodeUsed : ConnectFailure

    /** The secret or the recovery key does not open this vault. */
    data object WrongKey : ConnectFailure
    data object OwnerRefused : ConnectFailure

    /** The computer answered with a copy that this phone cannot open. */
    data object NotForThisPhone : ConnectFailure

    /** What the server keeps for the phone is not what the phone sent. */
    data object NotVerified : ConnectFailure
    data class Vault(val why: Refusal) : ConnectFailure
}

sealed interface ConnectOutcome {
    class Connected(val device: ConnectedDevice, val vaultKey: VaultKey, val vault: OpenedVault.Ok) : ConnectOutcome
    data class Failed(val why: ConnectFailure) : ConnectOutcome
}

private const val KEY_ID_BYTES = 12
private const val MAX_LABEL = 100

private fun unwrapped(row: StoredKey, kind: WrappingKind, vaultId: String, secret: ByteArray): VaultKey? =
    fromBase64url(row.wrapped)?.let { unwrapVaultKey(WrappingSecret(kind, vaultId, secret), it) }

private fun pairingRow(remote: RemoteVault, code: PairingCode): StoredKey? =
    remote.keys.find { it.keyId == code.pairId && it.kind == KIND_PAIRING }?.takeIf { remote.vaultId == code.vaultId }

private fun vaultKeyOf(remote: RemoteVault, way: WayIn): VaultKey? = when (way) {
    is WayIn.Code -> pairingRow(remote, way.code)?.let { unwrapped(it, WrappingKind.Pairing, remote.vaultId, way.code.secret) }
    is WayIn.Paper -> remote.keys.filter { it.kind == KIND_RECOVERY }
        .firstNotNullOfOrNull { unwrapped(it, WrappingKind.Recovery, remote.vaultId, way.key) }
}

internal fun newKeyId(): String = toBase64url(randomBytes(KEY_ID_BYTES))

internal fun labelOf(name: String): String = name.take(MAX_LABEL).ifBlank { "Android" }

internal fun failed(why: ConnectFailure): ConnectOutcome = ConnectOutcome.Failed(why)

/** Specs: vault-android design §3. Trouble with the network is an `IOException`, and it too leaves nothing on the phone. */
suspend fun connectPhone(way: WayIn, transport: VaultTransport, phone: PhoneKeys, label: String): ConnectOutcome {
    val remote = transport.load() ?: return failed(ConnectFailure.Vault(Refusal.NoVault))
    if (way is WayIn.Code && pairingRow(remote, way.code) == null) {
        return failed(ConnectFailure.CodeUsed)
    }
    val vaultKey = vaultKeyOf(remote, way) ?: return failed(ConnectFailure.WrongKey)
    val lastSeen = if (way is WayIn.Code) way.code.revision else 0
    return when (val vault = openRemoteVault(vaultKey, remote, remote.vaultId, lastSeen)) {
        is OpenedVault.Refused -> failed(ConnectFailure.Vault(vault.why))
        is OpenedVault.Ok -> NewDevice(transport, phone, vaultKey, vault).connect(way, labelOf(label))
    }
}

/** From here on the vault is open; what is left is to give the phone its own copy of the key. */
private class NewDevice(
    private val transport: VaultTransport,
    private val phone: PhoneKeys,
    private val vaultKey: VaultKey,
    private val vault: OpenedVault.Ok,
) {
    private val vaultId = vault.remote.vaultId
    private val keyId = newKeyId()

    suspend fun connect(way: WayIn, label: String): ConnectOutcome {
        var isDone = false
        try {
            val why = register(label)
            isDone = why == null
            if (why != null) {
                return failed(why)
            }
        } finally {
            if (!isDone) {
                /* A row that got to the server stays there: without this key it opens nothing. */
                withContext(NonCancellable) { phone.forget(keyId) }
            }
        }
        if (way is WayIn.Code) {
            removePairing(way.code.pairId)
        }
        return ConnectOutcome.Connected(device(), vaultKey, vault)
    }

    private fun device(): ConnectedDevice = ConnectedDevice(vaultId, keyId, vault.manifest.revision)

    private suspend fun register(label: String): ConnectFailure? {
        val pair = phone.create(keyId)
        val wrapped = wrapForDevice(vaultId, pair.publicKey, vaultKey) ?: return ConnectFailure.NotVerified
        if (!phone.askOwner()) {
            return ConnectFailure.OwnerRefused
        }
        /* Opened with the new key before it is sent, and compared with the server's row after: the same text opens too. */
        if (unwrapForDevice(vaultId, pair, wrapped)?.sameAs(vaultKey) != true) {
            return ConnectFailure.NotVerified
        }
        val row = StoredKey(keyId, KIND_DEVICE, label, toBase64url(wrapped))
        val kept = if (transport.addKey(row)) transport.load() else null
        if (kept?.vaultId != vaultId || row !in kept.keys) {
            return ConnectFailure.NotVerified
        }
        phone.remember(device(), vault.remote.copy(keys = kept.keys))
        return null
    }

    /** A pairing copy that stays is no reason to fail: it opens nothing without its secret, and the server drops it soon. */
    private suspend fun removePairing(pairId: String) {
        try {
            transport.removePairing(pairId)
        } catch (_: IOException) {
            /* No network. */
        }
    }
}
