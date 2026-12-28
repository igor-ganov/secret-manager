package com.undeadliner.secret.app

import com.undeadliner.secret.crypto.VaultKey
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.unwrapForDevice
import com.undeadliner.secret.device.DeviceKeystore
import com.undeadliner.secret.pairing.ConnectedDevice
import com.undeadliner.secret.vault.KIND_DEVICE
import com.undeadliner.secret.vault.RemoteVault
import com.undeadliner.secret.vault.StoredKey
import com.undeadliner.secret.vault.VaultClient

/** An unlocked vault: from the fingerprint to the lock. */
class OpenSession(val device: ConnectedDevice, val vaultKey: VaultKey, graph: Graph) {
    val client: VaultClient =
        VaultClient(graph.transport, vaultKey, device.vaultId, graph.files.seenBy(device), graph.files::saveAnswer)
}

/** What the owner may disconnect: never this phone itself and never the recovery key (VA-2.6). */
fun RemoteVault.devicesBeside(device: ConnectedDevice): List<StoredKey> = keys.filter { it.kind == KIND_DEVICE && it.keyId != device.keyId }

fun RemoteVault.hasKeyOf(device: ConnectedDevice): Boolean = keys.any { it.keyId == device.keyId && it.kind == KIND_DEVICE }

/** `null` when the answer holds no copy for this phone, or one that does not open. */
fun unlockWith(device: ConnectedDevice, answer: RemoteVault): VaultKey? {
    val pair = DeviceKeystore.load(device.keyId) ?: throw DeviceKeyLost()
    return answer.keys.find { it.keyId == device.keyId && it.kind == KIND_DEVICE }
        ?.takeIf { answer.vaultId == device.vaultId }
        ?.let { fromBase64url(it.wrapped) }
        ?.let { unwrapForDevice(device.vaultId, pair, it) }
}
