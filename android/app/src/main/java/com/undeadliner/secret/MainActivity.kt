package com.undeadliner.secret

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.undeadliner.secret.app.AppModel
import com.undeadliner.secret.app.Graph
import com.undeadliner.secret.app.SecretApplication
import com.undeadliner.secret.push.AskNotice
import com.undeadliner.secret.ui.SecretApp
import com.undeadliner.secret.ui.SecretTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val graph: Graph by lazy { (application as SecretApplication).graph }
    private val model: AppModel by viewModels { viewModelFactory { initializer { AppModel(graph) } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        protectScreen()
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            take(intent)
        }
        setContent {
            SecretTheme { SecretApp(model, graph) }
        }
    }

    /** The list of recent applications never shows the vault; screenshots are the owner's choice. */
    private fun protectScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
        }
        secure(graph.settings.blocksScreenshots.value)
        lifecycleScope.launch { graph.settings.blocksScreenshots.collect(::secure) }
    }

    private fun secure(isOn: Boolean): Unit = window.setFlags(if (isOn) FLAG_SECURE else 0, FLAG_SECURE)

    /** Android 12 takes the picture for that list on leaving, and only a secure window keeps it empty. */
    private fun hideFromOldRecents(isHidden: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            secure(isHidden || graph.settings.blocksScreenshots.value)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** Nothing is left of an answer when the window is made anew. */
    private fun take(intent: Intent) {
        followNotification(intent)
        intent.data = null
    }

    /** By the name that only this application can start: an unlock on this way may also stand for the finger of an answer (AP-3.4). */
    private fun followNotification(intent: Intent) {
        if (intent.component?.className == AskNotice.DOOR) {
            model.callToRequests()
        }
        if (intent.component?.className == AskNotice.TERMINAL_DOOR) {
            model.terminal.call()
        }
        intent.data?.let(graph::returned)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        graph.front.pressed(event)
        return super.dispatchTouchEvent(event)
    }

    override fun onStart() {
        super.onStart()
        model.shown()
    }

    override fun onResume() {
        super.onResume()
        hideFromOldRecents(false)
        if (hasWindowFocus()) {
            graph.front.focused(this)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && lifecycle.currentState == Lifecycle.State.RESUMED) {
            graph.front.focused(this)
        }
    }

    override fun onPause() {
        graph.front.paused(this)
        hideFromOldRecents(true)
        super.onPause()
    }

    override fun onStop() {
        model.hidden()
        super.onStop()
    }
}
