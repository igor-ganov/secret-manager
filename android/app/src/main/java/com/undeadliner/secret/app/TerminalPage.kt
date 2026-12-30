package com.undeadliner.secret.app

import com.undeadliner.secret.device.FrontActivity
import com.undeadliner.secret.signin.BrowserPage
import com.undeadliner.secret.signin.CallbackListener
import com.undeadliner.secret.terminal.Fields
import com.undeadliner.secret.terminal.TerminalVisit
import com.undeadliner.secret.terminal.VISIT_MS
import com.undeadliner.secret.terminal.Visited
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The terminal's page in the browser. Its answer comes to the listener, or by [back] where a browser does not let it go there. */
class TerminalPage(private val front: FrontActivity, private val back: Flow<Fields>, private val page: () -> BrowserPage) {
    /** [isClosed] ends when the owner is back in the application without an answer. */
    suspend fun visit(make: (port: Int) -> TerminalVisit, isClosed: suspend () -> Unit): Visited {
        var made: TerminalVisit? = null
        return CallbackListener(page(), { made?.read(it) != null }).use { listener ->
            val visit = withContext(Dispatchers.Default) { make(listener.port) }.also { made = it }
            coroutineScope {
                val returned = async { back.mapNotNull(visit::read).first() }
                if (!withContext(Dispatchers.Main) { front.openBrowser(visit.address) }) {
                    returned.cancel()
                    return@coroutineScope Visited.NoBrowser
                }
                val answered = async { checkNotNull(visit.read(listener.answer())) }
                val closed = async { isClosed() }
                withTimeoutOrNull(VISIT_MS) {
                    select<Visited> {
                        answered.onAwait(Visited::Answered)
                        returned.onAwait(Visited::Answered)
                        closed.onAwait { Visited.Closed }
                    }
                }.also { coroutineContext.cancelChildren() } ?: Visited.TimedOut
            }
        }
    }
}
