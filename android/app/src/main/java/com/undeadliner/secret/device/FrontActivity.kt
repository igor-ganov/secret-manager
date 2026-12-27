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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine

private enum class Answer { Owner, Refused, TakenBySystem }

private class PromptAnswer(private val waiting: CancellableContinuation<Answer>) : BiometricPrompt.AuthenticationCallback() {
    private fun answer(answer: Answer) {
        if (waiting.isActive) {
            waiting.resume(answer)
        }
    }

    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult): Unit = answer(Answer.Owner)
    override fun onAuthenticationError(errorCode: Int, errString: CharSequence): Unit =
        answer(if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) Answer.TakenBySystem else Answer.Refused)
}

private const val PROMPTS = 3
private const val BETWEEN_PROMPTS_MS = 500L

/** The window on the screen, for what only a window can ask: a fingerprint, the browser. */
class FrontActivity(private val context: Context) {
    private val front = MutableStateFlow<Activity?>(null)

    /** Resumed and with the focus: right after the resume the system still refuses to ask for a fingerprint. */
    fun focused(activity: Activity) {
        front.value = activity
    }

    fun paused(activity: Activity) {
        front.compareAndSet(activity, null)
    }

    fun hasScreenLock(): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Waits until the application is on the screen, and asks again when it was not the owner who closed the question. */
    suspend fun askOwner(): Boolean {
        repeat(PROMPTS) {
            when (prompt(front.filterNotNull().first())) {
                Answer.Owner -> return true
                Answer.Refused -> return false
                Answer.TakenBySystem -> delay(BETWEEN_PROMPTS_MS)
            }
        }
        return false
    }

    private suspend fun prompt(activity: Activity): Answer =
        suspendCancellableCoroutine { waiting ->
            val cancel = CancellationSignal()
            waiting.invokeOnCancellation { cancel.cancel() }
            BiometricPrompt.Builder(activity)
                .setTitle(activity.getString(R.string.unlock_title))
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .setConfirmationRequired(false)
                .build()
                .authenticate(cancel, activity.mainExecutor, PromptAnswer(waiting))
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
