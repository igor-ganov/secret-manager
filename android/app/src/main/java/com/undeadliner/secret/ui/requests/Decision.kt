package com.undeadliner.secret.ui.requests

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.AnswerOutcome
import com.undeadliner.secret.approval.Approver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

typealias Work = suspend Approver.() -> AnswerOutcome

/** Where a request stands on the screen; an answer stays for a moment before the page closes. */
enum class Stage(@DrawableRes val icon: Int?, val restMs: Long) {
    Asking(null, 0),
    Granted(R.drawable.ic_check, 1_100),
    Refused(R.drawable.ic_close, 600),
}

/** Sends one answer at a time and keeps what went wrong. */
class Decision(private val answer: suspend (Work) -> Notice?, private val scope: CoroutineScope) {
    var isBusy: Boolean by mutableStateOf(false)
        private set
    var notice: Notice? by mutableStateOf(null)
        private set
    var stage: Stage by mutableStateOf(Stage.Asking)
        private set
    val isOpen: Boolean get() = !isBusy && stage == Stage.Asking

    fun grant(work: Work, onDone: () -> Unit): Unit = make(work, Stage.Granted, onDone)

    fun refuse(work: Work, onDone: () -> Unit): Unit = make(work, Stage.Refused, onDone)

    private fun make(work: Work, end: Stage, onDone: () -> Unit) {
        if (!isOpen) {
            return
        }
        isBusy = true
        notice = null
        scope.launch {
            notice = answer(work)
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
fun rememberDecision(answer: suspend (Work) -> Notice?): Decision {
    val scope = rememberCoroutineScope()
    return remember { Decision(answer, scope) }
}

