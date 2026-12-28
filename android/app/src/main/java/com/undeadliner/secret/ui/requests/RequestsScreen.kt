package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Inbox
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.Answered
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.push.AskNotice
import com.undeadliner.secret.ui.Banner
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.SCREEN_PADDING
import com.undeadliner.secret.ui.Section
import com.undeadliner.secret.ui.textOf

/** What waits for an answer, and what has been answered. */
@Composable
fun RequestsScreen(inbox: Inbox, notice: AskNotice, onOpen: (String) -> Unit, onSignIn: () -> Unit, onBack: () -> Unit) {
    val isAllowed = rememberIsAllowed(notice)
    Page(stringResource(R.string.requests), onBack) { inner ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = SCREEN_PADDING, end = SCREEN_PADDING,
                top = inner.calculateTopPadding() + 8.dp, bottom = inner.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            inbox.notice?.let { why ->
                item(key = "notice") {
                    Banner(stringResource(textOf(why)), actionLabel = stringResource(R.string.sign_in).takeIf { why == Notice.SignInNeeded }, onAction = onSignIn)
                }
            }
            if (!isAllowed) {
                item(key = "allow") { NotificationOffer(notice) }
            }
            if (inbox.waiting.isEmpty() && inbox.notice == null) {
                item(key = "none") { NothingWaits() }
            }
            items(inbox.waiting.sortedBy { it is Waiting.NewComputer }, key = { "${it::class.simpleName} ${it.id}" }) { waiting ->
                if (waiting is Waiting.NewComputer) ComputerNews(waiting) else WaitingCard(waiting) { onOpen(waiting.id) }
            }
            if (inbox.history.isNotEmpty()) {
                item(key = "history") { Section(R.string.history) }
            }
            items(inbox.history, key = { "answered ${it.id}" }) { AnsweredRow(it) }
        }
    }
}

@Composable
private fun NothingWaits() {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.requests_none), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.requests_none_text), textAlign = TextAlign.Center)
    }
}

@Composable
private fun WaitingCard(waiting: Waiting, onOpen: () -> Unit) {
    Card(onClick = onOpen, modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Glyph(R.drawable.ic_key, Modifier.size(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(subjectOf(waiting), style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(shown(waiting.label), style = MaterialTheme.typography.bodyMedium)
                (waiting as? Waiting.Question)?.let {
                    Text(shown(it.ask.reason), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Text(timeOf(waiting.since), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Nothing to press: without the link nobody knows whose computer this is. */
@Composable
private fun ComputerNews(computer: Waiting.NewComputer) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Glyph(R.drawable.ic_computer, Modifier.size(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(shown(computer.label), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.computer_waits), style = MaterialTheme.typography.bodyMedium)
                Text(timeOf(computer.since), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun AnsweredRow(answered: Answered) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(outcomeOf(answered), style = MaterialTheme.typography.bodyLarge)
        val who = listOf(shown(answered.computer), shown(answered.program)).filter(String::isNotEmpty).joinToString(" · ")
        Text(who, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (answered.reason.isNotEmpty()) {
            Text(shown(answered.reason), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(timeOf(answered.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
}
