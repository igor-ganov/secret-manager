package com.undeadliner.secret.ui.entries

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.AppModel
import com.undeadliner.secret.app.AppState
import com.undeadliner.secret.app.Sync
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.Banner
import com.undeadliner.secret.ui.ChoiceChip
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.IconAction
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.SCREEN_PADDING
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.grouped
import com.undeadliner.secret.vault.groupsOf
import com.undeadliner.secret.vault.search

/** What the owner is looking for; it survives opening an entry, but not a lock. */
@Stable
class ListFilter(val scroll: LazyListState) {
    var query: String by mutableStateOf("")
    var group: String? by mutableStateOf(null)
}

@Composable
fun rememberListFilter(): ListFilter = rememberLazyListState().let { scroll -> remember(scroll) { ListFilter(scroll) } }

/* Room for the last row above the button. */
private val BELOW_BUTTON = 96.dp

@Composable
fun ListScreen(
    state: AppState.Open,
    filter: ListFilter,
    model: AppModel,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
    onSettings: () -> Unit,
    waiting: Int,
    onRequests: () -> Unit,
    news: @Composable () -> Unit,
) {
    Page(
        title = stringResource(R.string.vault),
        actions = {
            IconAction(R.drawable.ic_refresh, stringResource(R.string.refresh), enabled = state.sync != Sync.Working, onClick = model::refresh)
            IconAction(R.drawable.ic_lock, stringResource(R.string.lock_now), onClick = model::lock)
            IconAction(R.drawable.ic_settings, stringResource(R.string.settings), onClick = onSettings)
        },
        floating = {
            if (state.canEdit) {
                ExtendedFloatingActionButton(
                    onClick = onAdd,
                    /* Material keeps the text from TalkBack here and expects the picture to speak. */
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.add)) },
                    text = { Text(stringResource(R.string.add)) },
                )
            }
        },
    ) { inner ->
        Entries(state, filter, inner, onCopy, onOpen) {
            SyncBanner(state, model::refresh, model::signInAgain)
            RequestsBanner(waiting, onRequests)
            news()
        }
    }
}

/** Someone waits: this is above everything else on the first screen. */
@Composable
private fun RequestsBanner(waiting: Int, onOpen: () -> Unit) {
    if (waiting > 0) {
        Banner(
            text = pluralStringResource(R.plurals.banner_requests, waiting, waiting),
            modifier = Modifier.padding(horizontal = SCREEN_PADDING, vertical = 8.dp),
            container = MaterialTheme.colorScheme.primaryContainer,
            icon = R.drawable.ic_bell,
            actionLabel = stringResource(R.string.requests_show),
            onAction = onOpen,
        )
    }
}

@Composable
private fun Entries(
    state: AppState.Open,
    filter: ListFilter,
    inner: PaddingValues,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
    banner: @Composable () -> Unit,
) {
    val groups = remember(state.entries) { groupsOf(state.entries) }
    val group = filter.group.takeIf(groups::contains)
    val found = remember(state.entries, filter.query, group) { grouped(search(state.entries, filter.query, group)) }
    val direction = LocalLayoutDirection.current
    Column(Modifier.fillMaxSize().padding(top = inner.calculateTopPadding(), start = inner.calculateStartPadding(direction), end = inner.calculateEndPadding(direction))) {
        /* Above the list, not in it: news must be seen from any place of the list. */
        banner()
        LazyColumn(state = filter.scroll, contentPadding = PaddingValues(bottom = inner.calculateBottomPadding() + BELOW_BUTTON)) {
            if (state.entries.isNotEmpty()) {
                item(key = "search") { SearchField(filter) }
                item(key = "groups") { GroupChips(groups, group) { filter.group = it } }
            }
            found.forEach { (name, entries) ->
                item(key = "group $name") { GroupHeader(name) }
                items(entries, key = OpenedEntry::entryId) { EntryRow(it, onCopy) { onOpen(it.entryId) } }
            }
            if (found.isEmpty() && state.sync != Sync.Working) {
                item(key = "empty") { Empty(isVaultEmpty = state.entries.isEmpty()) }
            }
        }
    }
}

@Composable
private fun SearchField(filter: ListFilter) {
    OutlinedTextField(
        value = filter.query,
        onValueChange = { filter.query = it },
        label = { Text(stringResource(R.string.search)) },
        leadingIcon = { Glyph(R.drawable.ic_search) },
        trailingIcon = {
            if (filter.query.isNotEmpty()) {
                IconAction(R.drawable.ic_close, stringResource(R.string.search_clear)) { filter.query = "" }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SCREEN_PADDING, vertical = 4.dp),
    )
}

@Composable
private fun GroupChips(groups: List<String>, chosen: String?, onChoose: (String?) -> Unit) {
    if (groups.size < 2) {
        return
    }
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = SCREEN_PADDING, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChoiceChip(stringResource(R.string.all_groups), chosen == null) { onChoose(null) }
        groups.forEach { group ->
            ChoiceChip(groupName(group), chosen == group) { onChoose(group) }
        }
    }
}

@Composable
private fun GroupHeader(group: String) {
    Text(
        groupName(group),
        Modifier.fillMaxWidth().padding(start = SCREEN_PADDING, end = SCREEN_PADDING, top = 16.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun EntryRow(opened: OpenedEntry, onCopy: (String) -> Unit, onOpen: () -> Unit) {
    val entry = opened.entry
    val text = remember(entry.value) { entry.value.text() }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).heightIn(min = 72.dp).padding(start = SCREEN_PADDING, end = 4.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Glyph(iconOf(entry.kind), Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(shown(entry.name), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            entry.login.orEmpty().ifEmpty { entry.description }.let(::shown).takeIf(String::isNotEmpty)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        text?.let { IconAction(R.drawable.ic_copy, stringResource(R.string.copy_value_of, shown(entry.name))) { onCopy(it) } }
    }
}

@Composable
private fun Empty(isVaultEmpty: Boolean) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(if (isVaultEmpty) R.string.empty_title else R.string.nothing_found), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (isVaultEmpty) {
            Text(stringResource(R.string.empty_text), textAlign = TextAlign.Center)
        }
    }
}
