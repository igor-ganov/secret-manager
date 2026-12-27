package com.undeadliner.secret.app

import com.undeadliner.secret.vault.OpenedEntry

enum class ConnectStep { Choosing, SigningIn, Connecting }

/** The phone has asked; a computer has to answer. */
data class Asked(val fingerprint: String, val isOffline: Boolean)

/** How the entries on the screen relate to the server's. Only a live vault can be changed. */
sealed interface Sync {
    data object Working : Sync
    data object Live : Sync
    data class Stale(val why: Notice) : Sync
}

sealed interface AppState {
    data object Starting : AppState
    data class Connect(val step: ConnectStep = ConnectStep.Choosing, val notice: Notice? = null, val asked: Asked? = null) : AppState
    data class Locked(val isBusy: Boolean = false, val notice: Notice? = null) : AppState
    data class Open(val entries: List<OpenedEntry>, val sync: Sync, val syncedAt: Long) : AppState {
        val canEdit: Boolean get() = sync !is Sync.Stale
    }
}
