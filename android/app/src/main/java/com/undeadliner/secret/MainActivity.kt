package com.undeadliner.secret

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.undeadliner.secret.app.AppModel
import com.undeadliner.secret.app.Graph
import com.undeadliner.secret.app.SecretApplication
import com.undeadliner.secret.ui.SecretApp
import com.undeadliner.secret.ui.SecretTheme

class MainActivity : ComponentActivity() {
    private val graph: Graph by lazy { (application as SecretApplication).graph }
    private val model: AppModel by viewModels { viewModelFactory { initializer { AppModel(graph) } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.SECURE_WINDOW) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }
        enableEdgeToEdge()
        setContent {
            SecretTheme { SecretApp(model, graph) }
        }
    }

    override fun onStart() {
        super.onStart()
        model.shown()
    }

    override fun onResume() {
        super.onResume()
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
        super.onPause()
    }

    override fun onStop() {
        model.hidden()
        super.onStop()
    }
}
