package com.undeadliner.secret.ui.terminal

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.TerminalState
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.READABLE_WIDTH
import com.undeadliner.secret.ui.SCREEN_PADDING
import com.undeadliner.secret.ui.ScrollingColumn
import com.undeadliner.secret.ui.requests.HeroWords
import com.undeadliner.secret.ui.requests.Looking
import com.undeadliner.secret.ui.requests.PageHero
import com.undeadliner.secret.ui.requests.QuietLine
import com.undeadliner.secret.ui.requests.ReasonBubble
import com.undeadliner.secret.ui.requests.Stage
import com.undeadliner.secret.ui.requests.rememberEntrance
import com.undeadliner.secret.vault.StoredKey

private val BUTTON_HEIGHT = 56.dp

/** What can be pressed on the way to the terminal. */
interface TerminalPresses {
    fun connect(question: Waiting.Question)
    fun refuse(question: Waiting.Question)
    fun disconnect(device: StoredKey)
    fun again()
    fun openTerminal()
    fun close()
}

/** One computer on its way into the terminal; most of the time the browser is above this. */
@Composable
fun TerminalScreen(state: TerminalState, presses: TerminalPresses) {
    BackHandler(onBack = presses::close)
    when (state) {
        TerminalState.Looking -> Page(stringResource(R.string.terminal_title), presses::close) { inner -> ScrollingColumn(inner) { Looking(R.string.terminal_looking) } }
        is TerminalState.AtPage -> Told(stringResource(R.string.terminal_at_page), stringResource(R.string.terminal_at_page_text), R.drawable.ic_fingerprint, presses) { }
        is TerminalState.Choose -> Choice(state, presses)
        is TerminalState.KeyHeld -> KeyHeld(state, presses)
        is TerminalState.Done -> Told(stringResource(R.string.terminal_done, shown(state.label)), stringResource(R.string.terminal_done_text), R.drawable.ic_check, presses, Stage.Granted) {
            MainButton(stringResource(R.string.terminal_open), R.drawable.ic_forward, onPress = presses::openTerminal)
            QuietButton(stringResource(R.string.terminal_close), onPress = presses::close)
        }
        is TerminalState.Refused -> Told(stringResource(R.string.terminal_refused, shown(state.label)), stringResource(R.string.terminal_refused_text), R.drawable.ic_close, presses, Stage.Refused) { CloseButton(presses) }
        is TerminalState.Failed -> Page(stringResource(R.string.terminal_title), presses::close, bottom = { Bar { MainButton(stringResource(R.string.link_retry), R.drawable.ic_refresh, onPress = presses::again) } }) { inner ->
            ScrollingColumn(inner) { NoticeBanner(state.notice) }
        }
        is TerminalState.NotLetInHere -> Told(stringResource(R.string.terminal_not_here, shown(state.label)), stringResource(R.string.terminal_not_here_text), R.drawable.ic_warning, presses) { CloseButton(presses) }
        TerminalState.Nothing -> Told(stringResource(R.string.terminal_none), stringResource(R.string.terminal_none_text), R.drawable.ic_close, presses) { CloseButton(presses) }
    }
}

/** The computer, one sentence, one explanation, and what can be pressed. */
@Composable
private fun Told(headline: String, text: String, @DrawableRes badge: Int, presses: TerminalPresses, stage: Stage = Stage.Asking, buttons: @Composable ColumnScope.() -> Unit) {
    val entrance = rememberEntrance()
    Page(stringResource(R.string.terminal_title), presses::close, bottom = { Bar(buttons) }) { inner ->
        ScrollingColumn(inner) {
            PageHero(entrance, badge, stage)
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) { HeroWords(headline, warning = null, quiet = null) }
            Explained(text)
        }
    }
}

@Composable
private fun Choice(state: TerminalState.Choose, presses: TerminalPresses) {
    val entrance = rememberEntrance()
    val only = state.questions.singleOrNull()
    Page(
        stringResource(R.string.terminal_title),
        presses::close,
        bottom = {
            only?.let {
                Bar {
                    MainButton(stringResource(R.string.terminal_connect), R.drawable.ic_sign_in) { presses.connect(it) }
                    QuietButton(stringResource(R.string.refuse)) { presses.refuse(it) }
                }
            }
        },
    ) { inner ->
        ScrollingColumn(inner) {
            NoticeBanner(state.notice)
            PageHero(entrance, R.drawable.ic_sign_in, Stage.Asking)
            if (only == null) {
                HeroWords(stringResource(R.string.terminal_several), warning = null, quiet = null)
                state.questions.forEach { one -> MainButton(shown(one.label), R.drawable.ic_computer) { presses.connect(one) } }
            } else {
                HeroWords(stringResource(R.string.asks_terminal, shown(only.label)), warning = null) { QuietLine(shown(only.ask.program).ifEmpty { null }, only.since) }
                ReasonBubble(shown(only.label), shown(only.ask.reason))
            }
            Explained(stringResource(R.string.terminal_then))
        }
    }
}

/** The way out stands where the trouble is told. */
@Composable
private fun KeyHeld(state: TerminalState.KeyHeld, presses: TerminalPresses) {
    val entrance = rememberEntrance()
    Page(
        stringResource(R.string.terminal_title),
        presses::close,
        bottom = { Bar { state.holders.forEach { one -> MainButton(stringResource(R.string.terminal_disconnect, shown(one.label)), R.drawable.ic_fingerprint, !state.isBusy) { presses.disconnect(one) } } } },
    ) { inner ->
        ScrollingColumn(inner) {
            NoticeBanner(state.notice)
            PageHero(entrance, R.drawable.ic_key, Stage.Asking, isAlarming = true)
            HeroWords(stringResource(R.string.terminal_held), warning = null, quiet = null)
            Explained(stringResource(R.string.terminal_held_text))
        }
    }
}

@Composable
private fun Explained(text: String): Unit = Text(
    text,
    Modifier.fillMaxWidth(),
    style = MaterialTheme.typography.bodyLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = TextAlign.Center,
)

@Composable
private fun Bar(buttons: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().padding(start = SCREEN_PADDING, end = SCREEN_PADDING, top = 12.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { Column(Modifier.widthIn(max = READABLE_WIDTH), verticalArrangement = Arrangement.spacedBy(4.dp), content = buttons) }
}

@Composable
private fun MainButton(label: String, @DrawableRes icon: Int, isEnabled: Boolean = true, onPress: () -> Unit) {
    Button(onPress, Modifier.fillMaxWidth().heightIn(min = BUTTON_HEIGHT), isEnabled) {
        Glyph(icon, Modifier.size(24.dp))
        Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun QuietButton(label: String, onPress: () -> Unit): Unit = TextButton(onPress, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(label) }

@Composable
private fun CloseButton(presses: TerminalPresses): Unit = MainButton(stringResource(R.string.terminal_close), R.drawable.ic_check, onPress = presses::close)
