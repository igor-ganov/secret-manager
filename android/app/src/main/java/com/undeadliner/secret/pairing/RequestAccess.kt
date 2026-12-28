package com.undeadliner.secret.pairing

import com.undeadliner.secret.crypto.DevicePair
import com.undeadliner.secret.crypto.fromBase64url
import com.undeadliner.secret.crypto.toBase64url
import com.undeadliner.secret.crypto.unwrapForDevice
import com.undeadliner.secret.vault.KIND_DEVICE
import com.undeadliner.secret.vault.KIND_REQUEST
import com.undeadliner.secret.vault.NotTheOwner
import com.undeadliner.secret.vault.OpenedVault
import com.undeadliner.secret.vault.Refusal
import com.undeadliner.secret.vault.RemoteVault
import com.undeadliner.secret.vault.SignInNeeded
import com.undeadliner.secret.vault.StoredKey
import com.undeadliner.secret.vault.VaultHttpError
import com.undeadliner.secret.vault.VaultTransport
import com.undeadliner.secret.vault.openRemoteVault
import java.io.IOException
import java.security.MessageDigest

/** What asking a connected computer for access needs from the phone. */
interface RequestingPhone {
    /** The id of the request that was sent and not answered yet; it outlives the process. */
    suspend fun pending(): String?
    suspend fun keepPending(keyId: String)

    /** Forgets the request together with its key. */
    suspend fun dropPending()

    suspend fun create(keyId: String): DevicePair
    suspend fun load(keyId: String): DevicePair?
    suspend fun askOwner(): Boolean

    /** The request is answered: the device takes its place. */
    suspend fun remember(device: ConnectedDevice, answer: RemoteVault)

    suspend fun waiting(fingerprint: String, isOffline: Boolean)

    /** Returns when it is time to look again; not while the application is hidden. */
    suspend fun nextPoll()
}

private const val MISSES = 3

/** 80 bits: more than anybody can search through for a key that shows the same. */
private const val SHOWN_BYTES = 10

/** The start of the key's SHA-256, for example `0A1B 2C3D 4E5F 6071 8293`; the computer shows the same. */
fun fingerprintOf(publicKey: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(publicKey).take(SHOWN_BYTES).joinToString("") { "%02X".format(it) }.chunked(4).joinToString(" ")

private class Request(val keyId: String, val pair: DevicePair)

private sealed interface Look {
    data object Offline : Look
    data object NoVault : Look
    data object Missing : Look
    data object Waiting : Look
    class Answered(val remote: RemoteVault, val row: StoredKey) : Look
}

private fun lookFor(keyId: String, remote: RemoteVault?): Look {
    val row = remote?.keys?.find { it.keyId == keyId }
    return when {
        remote == null -> Look.NoVault
        row == null -> Look.Missing
        row.kind == KIND_DEVICE -> Look.Answered(remote, row)
        else -> Look.Waiting
    }
}

/** Specs: vault-android design §3. The sign-in is all the owner does; a computer that opens the vault does the rest. */
suspend fun requestAccess(transport: VaultTransport, phone: RequestingPhone, label: String): ConnectOutcome =
    AccessRequest(transport, phone, labelOf(label)).run()

private class AccessRequest(private val transport: VaultTransport, private val phone: RequestingPhone, private val label: String) {
    suspend fun run(): ConnectOutcome {
        var request = kept() ?: sent()
        var misses = 0
        while (true) {
            val look = look(request.keyId)
            when (look) {
                is Look.Answered -> return opened(request, look)
                Look.NoVault -> return failed(ConnectFailure.Vault(Refusal.NoVault))
                Look.Missing -> misses += 1
                Look.Waiting -> misses = 0
                Look.Offline -> Unit
            }
            if (misses == MISSES) {
                request = sent()
                misses = 0
            }
            phone.waiting(fingerprintOf(request.pair.publicKey), isOffline = look == Look.Offline)
            phone.nextPoll()
        }
    }

    private suspend fun kept(): Request? = phone.pending()?.let { keyId -> phone.load(keyId)?.let { Request(keyId, it) } }

    /** Kept before it is sent: a process that ends in between must not ask twice. */
    private suspend fun sent(): Request {
        phone.dropPending()
        val keyId = newKeyId()
        val request = Request(keyId, phone.create(keyId))
        phone.keepPending(keyId)
        phone.waiting(fingerprintOf(request.pair.publicKey), isOffline = false)
        try {
            transport.addKey(StoredKey(keyId, KIND_REQUEST, label, toBase64url(request.pair.publicKey)))
        } catch (refused: VaultHttpError) {
            phone.dropPending()
            throw refused
        }
        return request
    }

    /** A connection that breaks is waited out; the owner has to do something about the other two. */
    private suspend fun look(keyId: String): Look = try {
        lookFor(keyId, transport.load())
    } catch (error: IOException) {
        if (error is SignInNeeded || error is NotTheOwner) throw error else Look.Offline
    }

    private suspend fun opened(request: Request, answer: Look.Answered): ConnectOutcome {
        if (!phone.askOwner()) {
            return failed(ConnectFailure.OwnerRefused)
        }
        val remote = answer.remote
        val vaultKey = fromBase64url(answer.row.wrapped)?.let { unwrapForDevice(remote.vaultId, request.pair, it) }
        if (vaultKey == null) {
            phone.dropPending()
            return failed(ConnectFailure.NotForThisPhone)
        }
        return when (val vault = openRemoteVault(vaultKey, remote, remote.vaultId, 0)) {
            is OpenedVault.Refused -> failed(ConnectFailure.Vault(vault.why))
            is OpenedVault.Ok -> ConnectedDevice(remote.vaultId, request.keyId, vault.manifest.revision).let { device ->
                phone.remember(device, remote)
                ConnectOutcome.Connected(device, vaultKey, vault)
            }
        }
    }
}
