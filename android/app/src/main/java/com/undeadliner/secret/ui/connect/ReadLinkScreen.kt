package com.undeadliner.secret.ui.connect

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.ConnectLink
import com.undeadliner.secret.approval.parseConnectLink

/** The link of a computer, scanned from its screen or pasted. */
@Composable
fun ReadLinkScreen(onLink: (ConnectLink) -> Unit, onBack: () -> Unit) {
    var isTyping by remember { mutableStateOf(false) }
    BackHandler { if (isTyping) isTyping = false else onBack() }
    if (isTyping) {
        val words = TypeWords(R.string.link_title, R.string.link_hint, R.string.link_field, Notice.NotALink)
        TypeScreen(words, ::parseConnectLink, onLink, onBack = { isTyping = false })
    } else {
        ScanScreen(::parseConnectLink, onLink, onType = { isTyping = true }, onBack = onBack)
    }
}
