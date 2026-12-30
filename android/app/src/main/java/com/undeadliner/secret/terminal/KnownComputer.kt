package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.StoredClient
import kotlinx.serialization.Serializable

/** A computer the owner has let in on this phone, as it was then: the server cannot give it another name or key. */
@Serializable
data class KnownComputer(val clientId: String, val label: String, val publicKey: String)

fun knownOf(client: StoredClient): KnownComputer = KnownComputer(client.clientId, client.label, client.publicKey)
