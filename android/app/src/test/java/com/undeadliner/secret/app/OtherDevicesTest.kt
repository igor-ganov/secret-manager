package com.undeadliner.secret.app

import com.undeadliner.secret.Vectors
import com.undeadliner.secret.pairing.ConnectedDevice
import com.undeadliner.secret.vault.KIND_DEVICE
import com.undeadliner.secret.vault.KIND_REQUEST
import com.undeadliner.secret.vault.StoredKey
import org.junit.Assert.assertEquals
import org.junit.Test

class OtherDevicesTest {
    @Test
    fun `offers neither this phone nor the recovery key for disconnecting`() {
        val keys = listOf("mine" to KIND_DEVICE, "tablet" to KIND_DEVICE, "paper" to "recovery", "asking" to KIND_REQUEST, "code" to "pairing")
            .map { (id, kind) -> StoredKey(id, kind, id, "AA") }
        val vault = Vectors.remote.copy(keys = keys)
        assertEquals(listOf("tablet"), vault.devicesBeside(ConnectedDevice(vault.vaultId, "mine", 1)).map(StoredKey::keyId))
    }
}
