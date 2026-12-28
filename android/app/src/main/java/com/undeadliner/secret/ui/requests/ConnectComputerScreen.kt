package com.undeadliner.secret.ui.requests

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Attempt
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.app.RequestDesk
import com.undeadliner.secret.approval.ConnectLink
import com.undeadliner.secret.approval.LinkedComputer
import com.undeadliner.secret.approval.ProvenComputer
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn

/** The way from the link on a computer's screen to a connected computer. */
@Composable
fun ConnectComputerScreen(link: ConnectLink, desk: RequestDesk?, onAnswer: suspend (Work) -> Notice?, onDone: () -> Unit) {
    val decision = rememberDecision(onAnswer)
    var look by remember(link) { mutableStateOf<Attempt<LinkedComputer>?>(null) }
    var tries by remember(link) { mutableIntStateOf(0) }
    LaunchedEffect(link, desk, tries) {
        look = null
        look = desk?.linked(link)
    }
    when (val seen = look) {
        null -> Outcome(onDone) { Checking() }
        is Attempt.Failed -> Outcome(onDone) {
            NoticeBanner(seen.notice)
            Button(onClick = { tries += 1 }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.try_again)) }
        }
        is Attempt.Done -> when (val found = seen.value) {
            LinkedComputer.Gone -> Outcome(onDone) { NoticeBanner(Notice.RequestEnded) }
            LinkedComputer.NotProven -> Outcome(onDone) { NoticeBanner(Notice.NotProven) }
            is LinkedComputer.Proven -> ProvenScreen(found.computer, decision, onDone)
        }
    }
}

@Composable
private fun Checking() {
    val label = stringResource(R.string.computer_checking)
    LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = label })
}

@Composable
private fun Outcome(onDone: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onDone)
    Page(stringResource(R.string.wants_connect), onDone) { inner -> ScrollingColumn(inner, content = content) }
}

@Composable
private fun ProvenScreen(computer: ProvenComputer, decision: Decision, onDone: () -> Unit) {
    val client = computer.client
    val entrance = rememberEntrance()
    val reminder = stringResource(R.string.computer_only_yours)
    val isLarge = isTextLarge()
    val yes = Yes(stringResource(R.string.connect_computer), done = R.string.answered_connected) { decision.grant({ connect(computer) }, onDone) }
    BackHandler(onBack = onDone)
    Page(
        title = stringResource(R.string.wants_connect),
        onBack = onDone,
        bottom = { AnswerBar(decision, yes, { decision.refuse({ turnAway(client.clientId, client.label) }, onDone) }, reminder.takeUnless { isLarge }) },
    ) { inner ->
        ScrollingColumn(inner) {
            PageHero(entrance, R.drawable.ic_add, decision.stage)
            Column(Modifier.fillMaxWidth().entering(entrance, 1), horizontalAlignment = Alignment.CenterHorizontally) {
                HeroWords(stringResource(R.string.asks_connect, shown(client.label)), warning = null) { QuietLine(program = null, client.createdAt) }
                /* With a large text the bar has room for the answers only. */
                if (isLarge) WarningChip(reminder)
            }
            Column(Modifier.entering(entrance, 2)) {
                TellingRow(R.drawable.ic_bell, stringResource(R.string.computer_may))
                TellingRow(R.drawable.ic_fingerprint, stringResource(R.string.computer_waits_finger))
            }
        }
    }
}
