package com.undeadliner.secret.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.undeadliner.secret.BuildConfig
import com.undeadliner.secret.R
import com.undeadliner.secret.app.AppModel
import com.undeadliner.secret.app.AppState
import com.undeadliner.secret.app.Call
import com.undeadliner.secret.app.Graph
import com.undeadliner.secret.app.Inbox
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.ui.connect.ConnectScreen
import com.undeadliner.secret.ui.entries.EditScreen
import com.undeadliner.secret.ui.entries.EntryScreen
import com.undeadliner.secret.ui.entries.ListScreen
import com.undeadliner.secret.ui.entries.rememberListFilter
import com.undeadliner.secret.ui.requests.ConnectComputerScreen
import com.undeadliner.secret.ui.requests.NotificationOffer
import com.undeadliner.secret.ui.requests.RequestScreen
import com.undeadliner.secret.ui.requests.RequestsScreen
import com.undeadliner.secret.ui.requests.rememberIsAllowed
import com.undeadliner.secret.ui.terminal.TerminalPresses
import com.undeadliner.secret.ui.terminal.TerminalScreen
import com.undeadliner.secret.vault.StoredKey
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

@Composable
fun SecretApp(model: AppModel, graph: Graph) {
    val state by model.state.collectAsStateWithLifecycle()
    val terminal by model.terminal.state.collectAsStateWithLifecycle()
    Surface(color = MaterialTheme.colorScheme.background) {
        val now = state
        /* A locked vault would ask for the finger behind the terminal; an open one keeps what was being written. */
        if (terminal == null || now is AppState.Open) {
            Box(if (terminal == null) Modifier else Modifier.clearAndSetSemantics {}) { Vault(now, model, graph) }
        }
        terminal?.let { TerminalScreen(it, rememberPresses(model, graph, isVaultOpen = now is AppState.Open)) }
    }
}

@Composable
private fun Vault(state: AppState, model: AppModel, graph: Graph): Unit = when (state) {
    AppState.Starting -> Unit
    is AppState.Connect -> ConnectScreen(state, model::signInAndAsk, model::connect, model::cancelConnecting)
    is AppState.Locked -> LockedScreen(state, model::unlock, model::disconnect)
    is AppState.Open -> OpenVault(state, model, graph)
}

/** Who came for the terminal alone leaves the application with it: nobody asks him to open the vault. */
@Composable
private fun rememberPresses(model: AppModel, graph: Graph, isVaultOpen: Boolean): TerminalPresses {
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    return remember(activity, isVaultOpen) {
        object : TerminalPresses {
            override fun connect(question: Waiting.Question): Unit = model.terminal.connect(question)
            override fun refuse(question: Waiting.Question): Unit = model.terminal.refuse(question)
            override fun disconnect(device: StoredKey): Unit = model.terminal.disconnect(device)
            override fun again(): Unit = model.terminal.call()
            override fun openTerminal() {
                scope.launch { if (graph.front.openPage(BuildConfig.TERMINAL.substringBeforeLast('/'))) close() }
            }

            override fun close() {
                if (isVaultOpen) model.terminal.close() else activity?.finish()
            }
        }
    }
}

private sealed interface Route {
    data object Entries : Route
    data object Settings : Route
    data object Requests : Route
    data class Request(val waiting: Waiting) : Route
    data class Entry(val id: String) : Route

    /** `null` for a new entry. */
    data class Edit(val id: String?) : Route
}

/** Everything below is forgotten when the vault locks: nothing of it goes into a saved state. */
@Composable
private fun OpenVault(state: AppState.Open, model: AppModel, graph: Graph) {
    var route by remember { mutableStateOf<Route>(Route.Entries) }
    val filter = rememberListFilter()
    val desk by model.desk.collectAsStateWithLifecycle()
    val inbox = desk?.inbox?.collectAsStateWithLifecycle()?.value ?: Inbox()
    val call by model.call.collectAsStateWithLifecycle()
    val newer by graph.updates.version.collectAsStateWithLifecycle()
    /* A half-written entry is not thrown away for a notification: the requests come after it. */
    LaunchedEffect(call, route is Route.Edit) {
        if (call != Call.None && route !is Route.Edit) {
            route = desk?.inbox?.value?.only?.takeIf { call == Call.Ready }?.let(Route::Request) ?: Route.Requests
            if (call == Call.Ready) model.requestsSeen()
        }
    }
    val isAtRequests = route is Route.Requests || route is Route.Request
    LaunchedEffect(isAtRequests) { model.atRequests(isAtRequests) }
    /* One request needs no list to choose from. */
    val toRequests = { route = inbox.only?.let(Route::Request) ?: Route.Requests }
    BackHandler(enabled = route is Route.Settings || route is Route.Entry || route is Route.Requests) { route = Route.Entries }
    BackHandler(enabled = route is Route.Request) { route = Route.Requests }
    when (val here = route) {
        Route.Entries -> ListScreen(
            state = state,
            filter = filter,
            model = model,
            onCopy = graph.clipboard::copy,
            onOpen = { route = Route.Entry(it) },
            onAdd = { route = Route.Edit(null) },
            onSettings = { route = Route.Settings },
            waiting = inbox.toAnswer,
            onRequests = toRequests,
            news = { UpdateBanner(newer, Modifier.padding(horizontal = SCREEN_PADDING, vertical = 8.dp)) },
        )
        Route.Requests -> RequestsScreen(
            inbox = inbox,
            entries = state.entries,
            isLooking = call == Call.Looking || !inbox.isLoaded,
            notice = graph.notice,
            onSignIn = model::signInAgain,
            onOpen = { id -> inbox.waiting.find { it.id == id }?.let { route = Route.Request(it) } },
            onBack = { route = Route.Entries },
        )
        is Route.Request -> when (val waiting = here.waiting) {
            is Waiting.NewComputer -> {
                val looks = remember(desk, waiting) { desk?.meeting(waiting) ?: emptyFlow() }
                ConnectComputerScreen(waiting, looks, model::answer, onBack = { route = Route.Requests })
            }
            else -> RequestScreen(waiting, state.entries, model::answer, { request -> desk?.linkWish(request) }, model.terminal::connect, onBack = { route = Route.Requests })
        }
        Route.Settings -> SettingsScreen(
            settings = graph.settings,
            waiting = inbox.toAnswer,
            onRequests = toRequests,
            onBack = { route = Route.Entries },
            onDisconnect = model::disconnect,
            news = { UpdateBanner(newer) },
            devices = { Notifications(graph); OtherDevices(state, inbox, model) },
        )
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

@Composable
private fun Notifications(graph: Graph) {
    val status by graph.notifications.status.collectAsStateWithLifecycle()
    Section(R.string.notify_title)
    NotificationOffer(graph.notice)
    if (rememberIsAllowed(graph.notice)) {
        NotificationState(status)
    }
}

@Composable
private fun OtherDevices(state: AppState.Open, inbox: Inbox, model: AppModel): Unit = DevicesSection(
    computers = inbox.computers,
    devices = state.devices,
    onDisconnect = { computer -> model.answer { disconnect(computer) } },
    onRemove = model::removeDevice,
)
