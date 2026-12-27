package com.undeadliner.secret.device

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import com.undeadliner.secret.MainActivity
import com.undeadliner.secret.R
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine

private class PromptAnswer(private val waiting: CancellableContinuation<Boolean>) : BiometricPrompt.AuthenticationCallback() {
    private fun answer(isOwner: Boolean) {
        if (waiting.isActive) {
            waiting.resume(isOwner)
        }
    }

    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult): Unit = answer(true)
    override fun onAuthenticationError(errorCode: Int, errString: CharSequence): Unit = answer(false)
}

/** The window on the screen, for what only a window can ask: a fingerprint, the browser. */
class FrontActivity(private val context: Context) {
    private val front = MutableStateFlow<Activity?>(null)

    fun resumed(activity: Activity) {
        front.value = activity
    }

    fun paused(activity: Activity) {
        front.compareAndSet(activity, null)
    }

    fun hasScreenLock(): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Waits until the application is on the screen. */
    suspend fun askOwner(): Boolean {
        val activity = front.filterNotNull().first()
        return suspendCancellableCoroutine { waiting ->
            val cancel = CancellationSignal()
            waiting.invokeOnCancellation { cancel.cancel() }
            BiometricPrompt.Builder(activity)
                .setTitle(activity.getString(R.string.unlock_title))
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .setConfirmationRequired(false)
                .build()
                .authenticate(cancel, activity.mainExecutor, PromptAnswer(waiting))
        }
    }

    /** `false` when the phone has no browser. */
    suspend fun openBrowser(url: String): Boolean = try {
        CustomTabsIntent.Builder()
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
            .setBookmarksButtonEnabled(false)
            .setDownloadButtonEnabled(false)
            .build()
            .launchUrl(front.filterNotNull().first(), url.toUri())
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** The browser's tab is above our window in the same task; this takes it away. */
    fun returnToFront(): Unit = context.startActivity(
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    )
}
