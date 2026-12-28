package com.undeadliner.secret.ui.requests

import androidx.annotation.DrawableRes
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.AnswerOutcome
import com.undeadliner.secret.approval.Approver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

typealias Work = suspend Approver.() -> AnswerOutcome

/** [isSeen]: the owner has had the whole request on the screen. */
typealias AnswerWork = suspend (isSeen: Boolean, work: Work) -> Notice?

/** Where a request stands on the screen; an answer stays for a moment before the page closes. */
enum class Stage(@DrawableRes val icon: Int?, val restMs: Long) {
    Asking(null, 0),
    Granted(R.drawable.ic_check, 1_100),
    Refused(R.drawable.ic_close, 600),
}

/** Sends one answer at a time and keeps what went wrong. */
class Decision(private val answer: AnswerWork, private val scope: CoroutineScope) {
    var isBusy: Boolean by mutableStateOf(false)
        private set
    var notice: Notice? by mutableStateOf(null)
        private set
    var stage: Stage by mutableStateOf(Stage.Asking)
        private set
    val isOpen: Boolean get() = !isBusy && stage == Stage.Asking

    /** Set by the page when its end has been on the screen. */
    var isSeen: Boolean = false

    fun grant(work: Work, onDone: () -> Unit): Unit = make(Stage.Granted, onDone) { answer(isSeen, work) }

    fun refuse(work: Work, onDone: () -> Unit): Unit = make(Stage.Refused, onDone) { answer(false, work) }

    private fun make(end: Stage, onDone: () -> Unit, ask: suspend () -> Notice?) {
        if (!isOpen) {
            return
        }
        isBusy = true
        notice = null
        scope.launch {
            notice = ask()
            isBusy = false
            if (notice == null) {
                stage = end
                delay(end.restMs)
                onDone()
            }
        }
    }
}

@Composable
fun rememberDecision(answer: AnswerWork): Decision {
    val scope = rememberCoroutineScope()
    return remember { Decision(answer, scope) }
}


/** Once the end of the page has been on the screen, the request is seen in full. */
@Composable
fun SeeToTheEnd(decision: Decision, scroll: ScrollState) {
    LaunchedEffect(decision, scroll) {
        snapshotFlow { scroll.maxValue != Int.MAX_VALUE && !scroll.canScrollForward }.first { it }
        decision.isSeen = true
    }
}
