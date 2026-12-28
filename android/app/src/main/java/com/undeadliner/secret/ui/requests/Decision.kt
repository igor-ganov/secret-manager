package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.AnswerOutcome
import com.undeadliner.secret.approval.Approver
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.SCREEN_PADDING
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

typealias Work = suspend Approver.() -> AnswerOutcome

/** Sends one answer at a time and keeps what went wrong. */
class Decision(private val answer: suspend (Work) -> Notice?, private val scope: CoroutineScope) {
    var isBusy: Boolean by mutableStateOf(false)
        private set
    var notice: Notice? by mutableStateOf(null)
        private set

    fun make(work: Work, onDone: () -> Unit) {
        if (isBusy) {
            return
        }
        isBusy = true
        notice = null
        scope.launch {
            notice = answer(work)
            isBusy = false
            if (notice == null) {
                onDone()
            }
        }
    }
}

@Composable
fun rememberDecision(answer: suspend (Work) -> Notice?): Decision {
    val scope = rememberCoroutineScope()
    return remember { Decision(answer, scope) }
}

/**
 * The two answers, always on the screen, with what went wrong and what the yes means. Below each other when the text is large.
 * [yes] is `null` when there is only "no".
 */
@Composable
internal fun AnswerBar(decision: Decision, yes: Yes?, onRefuse: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(SCREEN_PADDING), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NoticeBanner(decision.notice)
            yes?.let { Text(it.about, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (decision.isBusy) {
                val label = stringResource(R.string.answering)
                LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = label })
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onRefuse, enabled = !decision.isBusy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.refuse)) }
                yes?.let {
                    Button(onClick = it.onPress, enabled = it.isReady && !decision.isBusy, modifier = Modifier.heightIn(min = 48.dp)) { Text(it.label) }
                }
            }
        }
    }
}
