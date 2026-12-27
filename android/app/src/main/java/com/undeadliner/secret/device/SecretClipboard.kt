package com.undeadliner.secret.device

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import com.undeadliner.secret.R
import com.undeadliner.secret.crypto.randomBytes
import com.undeadliner.secret.crypto.toBase64url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CLEAR_MS = 30_000L
private val SENSITIVE =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE"

/** Copies a secret, hides it from the system's preview and takes it away after half a minute. */
class SecretClipboard(private val context: Context, private val scope: CoroutineScope) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private var clearing: Job? = null

    fun copy(text: String) {
        val label = toBase64url(randomBytes(9))
        clipboard.setPrimaryClip(
            ClipData.newPlainText(label, text).apply {
                description.extras = PersistableBundle().apply { putBoolean(SENSITIVE, true) }
            },
        )
        /* Newer systems show by themselves that something was copied. */
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
        }
        clearing?.cancel()
        clearing = scope.launch {
            delay(CLEAR_MS)
            clear(label)
        }
    }

    /** While hidden we may not look (the answer is `null`), so the clipboard is cleared to be safe. */
    private fun clear(label: String) {
        val current = clipboard.primaryClipDescription?.label
        if (current == null || current == label) {
            clipboard.clearPrimaryClip()
        }
    }
}
