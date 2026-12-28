package com.undeadliner.secret.ui.requests

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Inbox
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.isLast
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.push.AskNotice
import com.undeadliner.secret.ui.Banner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.RoundIcon
import com.undeadliner.secret.ui.SCREEN_PADDING
import com.undeadliner.secret.ui.Section
import com.undeadliner.secret.ui.textOf
import com.undeadliner.secret.vault.OpenedEntry

private val LIST_ICON = 48.dp

/** What waits for an answer, and what has been answered. */
@Composable
fun RequestsScreen(inbox: Inbox, entries: List<OpenedEntry>, isLooking: Boolean, notice: AskNotice, onOpen: (String) -> Unit, onSignIn: () -> Unit, onBack: () -> Unit) {
    val isAllowed = rememberIsAllowed(notice)
    val entrance = rememberEntrance()
    val waiting = inbox.newestFirst
    val scroll = rememberLazyListState()
    /* The list keeps its place by the rows it shows, so a new first one would come in above the screen. */
    LaunchedEffect(waiting.firstOrNull()?.id) { scroll.animateScrollToItem(0) }
    Page(stringResource(R.string.requests), onBack) { inner ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = scroll,
            contentPadding = PaddingValues(
                start = SCREEN_PADDING, end = SCREEN_PADDING,
                top = inner.calculateTopPadding() + 8.dp, bottom = inner.calculateBottomPadding() + 24.dp,
            ),
        ) {
            inbox.notice?.let { why ->
                item(key = "notice") {
                    Banner(stringResource(textOf(why)), Modifier.padding(bottom = 12.dp), actionLabel = stringResource(R.string.sign_in).takeIf { why == Notice.SignInNeeded }, onAction = onSignIn)
                }
            }
            if (!isAllowed) {
                item(key = "allow") { Box(Modifier.padding(bottom = 12.dp)) { NotificationOffer(notice) } }
            }
            if (waiting.isEmpty() && inbox.notice == null) {
                item(key = "none") { if (isLooking) Looking(R.string.requests_looking) else NothingWaits(entrance, hasHistory = inbox.history.isNotEmpty()) }
            }
            itemsIndexed(waiting, key = { _, it -> "${it::class.simpleName} ${it.id}" }) { at, one ->
                WaitingRow(one, entries, dockedShape(at, waiting.size), Modifier.animateItem().padding(bottom = DOCK_GAP).entering(entrance, at), onOpen)
            }
            if (inbox.history.isNotEmpty()) {
                item(key = "history") { Box(Modifier.padding(top = 16.dp, bottom = 12.dp)) { Section(R.string.history) } }
            }
            itemsIndexed(inbox.history, key = { _, it -> "answered ${it.id}" }) { at, one -> AnsweredRow(one, isLast = at == inbox.history.lastIndex, Modifier.animateItem()) }
        }
    }
}

@Composable
private fun NothingWaits(entrance: Entrance, hasHistory: Boolean) {
    Column(Modifier.fillMaxWidth().padding(top = if (hasHistory) 16.dp else 72.dp, bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ComputerHero(R.drawable.ic_key, Modifier.entering(entrance, 0))
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp).entering(entrance, 1), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Text(stringResource(R.string.requests_none), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(stringResource(R.string.requests_none_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** The page of the request in small; every one of them can be answered. */
@Composable
private fun WaitingRow(waiting: Waiting, entries: List<OpenedEntry>, shape: Shape, modifier: Modifier, onOpen: (String) -> Unit) {
    Surface({ onOpen(waiting.id) }, modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.primaryContainer) { WaitingWords(waiting, entries) }
}

@Composable
private fun WaitingWords(waiting: Waiting, entries: List<OpenedEntry>) {
    val question = waiting as? Waiting.Question
    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        SmallComputer(badgeOf(waiting, entries))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(headlineOf(waiting, entries), style = MaterialTheme.typography.titleMedium)
            question?.let { Text(stringResource(R.string.quoted, shown(it.ask.reason)), style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            if (waiting is Waiting.NewComputer) {
                Text(stringResource(R.string.computer_waits), style = MaterialTheme.typography.bodyLarge)
            }
            Text(listOfNotNull(question?.ask?.program?.let(::shown)?.ifEmpty { null }, agoText(waiting.since)).joinToString(", "), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun SmallComputer(@DrawableRes badge: Int) {
    val colors = MaterialTheme.colorScheme
    Box {
        RoundIcon(R.drawable.ic_computer, size = LIST_ICON, container = colors.surface)
        RoundIcon(badge, Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp), 24.dp, colors.primary)
    }
}
