package com.undeadliner.secret

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.undeadliner.secret.app.SecretApplication
import com.undeadliner.secret.approval.parseConnectLink

/**
 * Takes the link of a computer and leaves at once. The system keeps the intent that has started a window for as long as the
 * window is in the list of recent applications; the secret must not be there, so the main window gets it through the memory
 * of the process.
 */
class ConnectLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val link = intent.dataString?.let(::parseConnectLink)
        (application as SecretApplication).graph.follow(link)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        intent = Intent()
        finishAndRemoveTask()
    }
}
