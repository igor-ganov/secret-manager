package com.undeadliner.secret.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.undeadliner.secret.R
import com.undeadliner.secret.app.AppModel
import com.undeadliner.secret.app.AppState
import com.undeadliner.secret.app.Call
import com.undeadliner.secret.app.Graph
import com.undeadliner.secret.app.Inbox
import com.undeadliner.secret.approval.ConnectLink
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.ui.connect.ConnectScreen
import com.undeadliner.secret.ui.connect.ReadLinkScreen
import com.undeadliner.secret.ui.entries.EditScreen
import com.undeadliner.secret.ui.entries.EntryScreen
import com.undeadliner.secret.ui.entries.ListScreen
import com.undeadliner.secret.ui.entries.rememberListFilter
import com.undeadliner.secret.ui.requests.ConnectComputerScreen
import com.undeadliner.secret.ui.requests.NotificationOffer
import com.undeadliner.secret.ui.requests.RequestScreen
import com.undeadliner.secret.ui.requests.RequestsScreen
import com.undeadliner.secret.ui.requests.rememberIsAllowed

@Composable
fun SecretApp(model: AppModel, graph: Graph) {
    val state by model.state.collectAsStateWithLifecycle()
    val link by graph.connectLink.collectAsStateWithLifecycle()
    Surface(color = MaterialTheme.colorScheme.background) {
        when (val now = state) {
            AppState.Starting -> Unit
            is AppState.Connect -> ConnectScreen(now, link != null, model::signInAndAsk, model::connect, model::cancelConnecting)
            is AppState.Locked -> LockedScreen(now, model::unlock, model::disconnect)
            is AppState.Open -> OpenVault(now, link, model, graph)
        }
    }
}

private sealed interface Route {
    data object Entries : Route
    data object Settings : Route
    data object Requests : Route
    data class Request(val waiting: Waiting) : Route
    data object ReadLink : Route
    data class Entry(val id: String) : Route

    /** `null` for a new entry. */
    data class Edit(val id: String?) : Route
}

/** Everything below is forgotten when the vault locks: nothing of it goes into a saved state. */
@Composable
private fun OpenVault(state: AppState.Open, link: ConnectLink?, model: AppModel, graph: Graph) {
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
    if (link != null && route !is Route.Edit) {
        key(link) {
            ConnectComputerScreen(link, desk, model::answer) {
                graph.forgetLink()
                route = Route.Requests
            }
        }
        return
    }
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
        is Route.Request -> RequestScreen(here.waiting, state.entries, model::answer, onBack = { route = Route.Requests })
        Route.Settings -> SettingsScreen(
            settings = graph.settings,
            waiting = inbox.toAnswer,
            onRequests = toRequests,
            onBack = { route = Route.Entries },
            onDisconnect = model::disconnect,
            news = { UpdateBanner(newer) },
            devices = { Notifications(graph); OtherDevices(state, inbox, model, onAdd = { route = Route.ReadLink }) },
        )
        Route.ReadLink -> ReadLinkScreen(graph::follow, onBack = { route = Route.Settings })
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
private fun OtherDevices(state: AppState.Open, inbox: Inbox, model: AppModel, onAdd: () -> Unit): Unit = DevicesSection(
    onAdd = onAdd,
    computers = inbox.computers,
    devices = state.devices,
    onDisconnect = { computer -> model.answer { disconnect(computer) } },
    onRemove = model::removeDevice,
)
