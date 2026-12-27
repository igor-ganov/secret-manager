package com.undeadliner.secret.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.undeadliner.secret.app.AppModel
import com.undeadliner.secret.app.AppState
import com.undeadliner.secret.app.Graph
import com.undeadliner.secret.ui.connect.ConnectScreen
import com.undeadliner.secret.ui.entries.EditScreen
import com.undeadliner.secret.ui.entries.EntryScreen
import com.undeadliner.secret.ui.entries.ListScreen
import com.undeadliner.secret.ui.entries.rememberListFilter

@Composable
fun SecretApp(model: AppModel, graph: Graph) {
    val state by model.state.collectAsStateWithLifecycle()
    Surface(color = MaterialTheme.colorScheme.background) {
        when (val now = state) {
            AppState.Starting -> Unit
            is AppState.Connect -> ConnectScreen(now, model::signInAndAsk, model::connect, model::cancelConnecting)
            is AppState.Locked -> LockedScreen(now, model::unlock, model::disconnect)
            is AppState.Open -> OpenVault(now, model, graph)
        }
    }
}

private sealed interface Route {
    data object Entries : Route
    data object Settings : Route
    data class Entry(val id: String) : Route

    /** `null` for a new entry. */
    data class Edit(val id: String?) : Route
}

/** Everything below is forgotten when the vault locks: nothing of it goes into a saved state. */
@Composable
private fun OpenVault(state: AppState.Open, model: AppModel, graph: Graph) {
    var route by remember { mutableStateOf<Route>(Route.Entries) }
    val filter = rememberListFilter()
    BackHandler(enabled = route is Route.Settings || route is Route.Entry) { route = Route.Entries }
    when (val here = route) {
        Route.Entries -> ListScreen(
            state = state,
            filter = filter,
            model = model,
            onCopy = graph.clipboard::copy,
            onOpen = { route = Route.Entry(it) },
            onAdd = { route = Route.Edit(null) },
            onSettings = { route = Route.Settings },
        )
        Route.Settings -> SettingsScreen(graph.settings, onBack = { route = Route.Entries }, onDisconnect = model::disconnect)
        is Route.Entry -> EntryScreen(
            opened = state.entries.find { it.entryId == here.id },
            canEdit = state.canEdit,
            onCopy = graph.clipboard::copy,
            onEdit = { route = Route.Edit(here.id) },
            onChange = model::change,
            onBack = { route = Route.Entries },
        )
        is Route.Edit -> EditScreen(
            opened = state.entries.find { it.entryId == here.id },
            entries = state.entries,
            onChange = model::change,
            onDone = { id -> route = id?.let(Route::Entry) ?: Route.Entries },
        )
    }
}
