package com.undeadliner.secret.ui.requests

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.ui.Banner
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.READABLE_WIDTH
import com.undeadliner.secret.ui.SCREEN_PADDING
import com.undeadliner.secret.ui.textOf
import kotlinx.coroutines.delay

/** The yes of a page; [icon] is the finger where the press itself asks for it. [spoken] says to TalkBack what will happen: the rows that show it may be off the screen. */
class Yes(val label: String, val spoken: String = label, val isReady: Boolean = true, val done: Int = R.string.answer_allowed, val icon: Int = R.drawable.ic_fingerprint, val onPress: () -> Unit)

private val BUTTON_HEIGHT = 56.dp

/** The answers, always on the screen, and what went wrong. [yes] is `null` when there is only "no". */
@Composable
fun AnswerBar(decision: Decision, yes: Yes?, onRefuse: () -> Unit, reminder: String? = null, @StringRes no: Int = R.string.refuse) {
    FeelAnswer(decision.stage)
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().padding(start = SCREEN_PADDING, end = SCREEN_PADDING, top = 12.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = READABLE_WIDTH), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            decision.notice?.let { Banner(stringResource(textOf(it)), Modifier.padding(bottom = 8.dp), container = colorOf(it)) }
            reminder?.let { WarningChip(it, Modifier.padding(bottom = 4.dp)) }
            Box(contentAlignment = Alignment.Center) {
                val isAnswered = decision.stage != Stage.Asking
                Column(Modifier.fillMaxWidth().then(if (isAnswered) Modifier.alpha(0f).clearAndSetSemantics {} else Modifier), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    yes?.let { YesButton(it, decision) }
                    RefuseButton(stringResource(no), isOnly = yes == null, isEnabled = decision.isOpen, onRefuse)
                }
                if (isAnswered) {
                    AnswerWord(decision.stage, yes?.done ?: R.string.answer_allowed)
                }
            }
        }
    }
}

/** The owner's own "not now" is no alarm. */
@Composable
private fun colorOf(notice: Notice): Color = with(MaterialTheme.colorScheme) { if (notice == Notice.NotConfirmed) secondaryContainer else errorContainer }

@Composable
private fun FeelAnswer(stage: Stage) {
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(stage) {
        when (stage) {
            Stage.Asking -> Unit
            Stage.Granted -> haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            Stage.Refused -> haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
        }
    }
}

private const val SETTLE_MS = 1_000L

/** A press that was meant for what stood here a moment ago gives nothing away. */
@Composable
private fun isSettled(isReady: Boolean): Boolean {
    var isSettled by remember { mutableStateOf(false) }
    LaunchedEffect(isReady) {
        isSettled = false
        if (isReady) {
            delay(SETTLE_MS)
            isSettled = true
        }
    }
    return isReady && isSettled
}

@Composable
private fun YesButton(yes: Yes, decision: Decision) {
    val spoken = if (decision.isBusy) stringResource(R.string.answering) else yes.spoken
    Button(
        onClick = yes.onPress,
        enabled = isSettled(yes.isReady) && decision.isOpen,
        modifier = Modifier.fillMaxWidth().heightIn(min = BUTTON_HEIGHT).semantics { contentDescription = spoken },
    ) {
        if (decision.isBusy) {
            CircularProgressIndicator(Modifier.size(24.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        } else {
            Glyph(yes.icon, Modifier.size(24.dp))
        }
        Text(yes.label, Modifier.padding(start = 12.dp).clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun RefuseButton(label: String, isOnly: Boolean, isEnabled: Boolean, onRefuse: () -> Unit) {
    if (isOnly) {
        FilledTonalButton(onRefuse, Modifier.fillMaxWidth().heightIn(min = BUTTON_HEIGHT), isEnabled) { Text(label, style = MaterialTheme.typography.titleMedium) }
    } else {
        TextButton(onRefuse, Modifier.fillMaxWidth().heightIn(min = 48.dp), isEnabled, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text(label) }
    }
}

/** In the place of the buttons, so that nothing on the page moves. */
@Composable
private fun AnswerWord(stage: Stage, @StringRes granted: Int) {
    Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        stage.icon?.let { Glyph(it, Modifier.size(28.dp)) }
        Text(stringResource(if (stage == Stage.Granted) granted else R.string.answered_no), style = MaterialTheme.typography.titleLarge)
    }
}
