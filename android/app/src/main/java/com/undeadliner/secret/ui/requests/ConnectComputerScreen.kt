package com.undeadliner.secret.ui.requests

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.app.noticeOf
import com.undeadliner.secret.approval.MeetingLook
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.isLast
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn
import com.undeadliner.secret.ui.textOf
import kotlinx.coroutines.flow.Flow

/** The computer and the code its screen has to show as well. Everything the owner needs is here; there is nothing to scan or to paste. */
@Composable
fun ConnectComputerScreen(computer: Waiting.NewComputer, looks: Flow<MeetingLook>, onAnswer: AnswerWork, onBack: () -> Unit) {
    val decision = rememberDecision(onAnswer)
    val entrance = rememberEntrance()
    val latest by looks.collectAsStateWithLifecycle(MeetingLook.Waiting(isAway = false))
    /* What the owner has decided about stays while the answer is on its way, and after it. */
    val decided = remember { mutableStateOf(latest) }
    if (decision.isOpen) decided.value = latest
    val look = decided.value
    val isLarge = isTextLarge()
    val scroll = rememberScrollState()
    if (look is MeetingLook.Met) SeeToTheEnd(decision, scroll)
    val reminder = stringResource(R.string.computer_only_same).takeIf { look is MeetingLook.Met }
    Page(
        title = stringResource(R.string.wants_connect),
        onBack = onBack,
        bottom = {
            /* The request is over: there is nothing left to refuse. */
            val isOver = look == MeetingLook.Silent || look == MeetingLook.Gone
            val onNo = if (isOver) onBack else ({ decision.refuse({ refuse(computer) }, onBack) })
            AnswerBar(decision, connectingYes(look, decision, onBack), onNo, reminder.takeUnless { isLarge }, if (isOver) R.string.back else R.string.refuse)
        },
    ) { inner ->
        ScrollingColumn(inner, scroll) {
            PageHero(entrance, R.drawable.ic_add, decision.stage, isAlarming = look == MeetingLook.Broken)
            Column(Modifier.fillMaxWidth().entering(entrance, 1), horizontalAlignment = Alignment.CenterHorizontally) {
                HeroWords(stringResource(R.string.asks_connect, shown(computer.label)), warning = null) { QuietLine(program = null, computer.since) }
            }
            CodeCard(look, Modifier.entering(entrance, 2))
            /* With a large text the bar has room for the answers only. */
            if (isLarge) reminder?.let { WarningChip(it) }
        }
    }
}

/** There is a button from the start, but nothing to press before the code is there; `null` when only "no" is left. */
@Composable
private fun connectingYes(look: MeetingLook, decision: Decision, onDone: () -> Unit): Yes? {
    val met = (look as? MeetingLook.Met)?.computer
    return if (met == null && look.isLast) {
        null
    } else {
        Yes(stringResource(R.string.connect_computer), isReady = met != null, done = R.string.answered_connected) { met?.let { decision.grant({ connect(it) }, onDone) } }
    }
}

private val CODE_HEIGHT = 152.dp

/** One place for the code, the wait for it and the reason why there is none, so that nothing moves when it comes. */
@Composable
private fun CodeCard(look: MeetingLook, modifier: Modifier) {
    val isBad = look.isLast && look !is MeetingLook.Met
    val color = if (isBad) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = color) {
        AnimatedContent(look, contentKey = { it::class }, contentAlignment = Alignment.Center, label = "code") { now ->
            Column(
                Modifier.fillMaxWidth().heightIn(min = CODE_HEIGHT).padding(20.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                Alignment.CenterHorizontally,
            ) { CodeWords(now) }
        }
    }
}

@Composable
private fun CodeWords(look: MeetingLook) {
    when (look) {
        is MeetingLook.Met -> {
            Words(stringResource(R.string.code_same))
            Code(look.computer.code)
        }
        is MeetingLook.Waiting -> Wait(if (look.isAway) R.string.code_away else R.string.code_coming)
        is MeetingLook.Trouble -> Wait(textOf(noticeOf(look.error) ?: Notice.Offline))
        MeetingLook.Broken -> Problem(R.string.code_broken)
        MeetingLook.Taken -> Problem(R.string.code_taken)
        MeetingLook.Silent -> Problem(R.string.code_silent)
        MeetingLook.Gone -> Problem(R.string.code_gone)
    }
}

@Composable
private fun Words(text: String): Unit = Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)

/** Two groups of three, as on the computer. TalkBack says one digit after another. */
@Composable
private fun Code(code: String) {
    val spoken = code.toList().joinToString(" ")
    Text(
        code.chunked(CODE_GROUP).joinToString("\u00a0"),
        Modifier.semantics { contentDescription = spoken },
        style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 28.sp, maxFontSize = MaterialTheme.typography.displayMedium.fontSize),
    )
}

private const val CODE_GROUP = 3

@Composable
private fun Wait(@StringRes text: Int) {
    CircularProgressIndicator(Modifier.size(32.dp).clearAndSetSemantics {}, color = LocalContentColor.current, strokeWidth = 3.dp)
    Words(stringResource(text))
}

@Composable
private fun Problem(@StringRes text: Int) {
    Glyph(R.drawable.ic_warning, Modifier.size(32.dp))
    Words(stringResource(text))
}
