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
import android.view.MotionEvent
import androidx.annotation.StringRes
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import com.undeadliner.secret.MainActivity
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.Confirming
import com.undeadliner.secret.signin.SignInWait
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

@StringRes
private fun titleOf(what: Confirming): Int = when (what) {
    Confirming.Grant -> R.string.confirm_grant
    Confirming.GrantNames -> R.string.confirm_grant_names
    Confirming.Save -> R.string.confirm_save
    Confirming.Connect -> R.string.confirm_connect
    Confirming.Disconnect -> R.string.confirm_disconnect
}

private const val PROMPTS = 3
private const val BETWEEN_PROMPTS_MS = 500L

/** What another application has put over this one at the last press. */
enum class Cover { None, Beside, Pressed }

private fun coverOf(press: MotionEvent): Cover = when {
    press.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0 -> Cover.Pressed
    press.flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED != 0 -> Cover.Beside
    else -> Cover.None
}

/** The window on the screen, for what only a window can ask: a fingerprint, the browser. */
class FrontActivity(private val context: Context) {
    private val front = MutableStateFlow<Activity?>(null)

    var cover: Cover = Cover.None
        private set

    fun pressed(press: MotionEvent) {
        if (press.actionMasked == MotionEvent.ACTION_DOWN) cover = coverOf(press)
    }

    /** Resumed and with the focus: right after the resume the system still refuses to ask for a fingerprint. */
    fun focused(activity: Activity) {
        front.value = activity
    }

    fun paused(activity: Activity) {
        front.compareAndSet(activity, null)
    }

    fun hasScreenLock(): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    fun isOnScreen(): Boolean = front.value != null

    /** Opening the vault. [isDeliberate]: the unlock will also stand for an answer, so a face alone is not enough. */
    suspend fun askOwner(isDeliberate: Boolean = false): Boolean = ask(R.string.unlock_title, isDeliberate)

    /** Something is given away: a face that only happens to be in front of the phone must not be enough. */
    suspend fun askOwner(what: Confirming, about: String): Boolean = ask(titleOf(what), isDeliberate = true, about)

    /** Waits until the application is on the screen, and asks again when it was not the owner who closed the question. */
    private suspend fun ask(@StringRes title: Int, isDeliberate: Boolean, about: String? = null): Boolean {
        repeat(PROMPTS) {
            when (prompt(front.filterNotNull().first(), title, isDeliberate, about)) {
                Answer.Owner -> return true
                Answer.Refused -> return false
                Answer.TakenBySystem -> delay(BETWEEN_PROMPTS_MS)
            }
        }
        return false
    }

    private suspend fun prompt(activity: Activity, @StringRes title: Int, isDeliberate: Boolean, about: String?): Answer =
        suspendCancellableCoroutine { waiting ->
            val cancel = CancellationSignal()
            waiting.invokeOnCancellation { cancel.cancel() }
            BiometricPrompt.Builder(activity)
                .setTitle(activity.getString(title))
                .apply { about?.let(::setDescription) }
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .setConfirmationRequired(isDeliberate)
                .build()
                .authenticate(cancel, activity.mainExecutor, PromptAnswer(waiting))
        }

    /** `false` when the phone has no browser. */
    suspend fun openBrowser(url: String): Boolean = open(url) { SignInWait.start(context) }

    /** The same for a page that sends no answer back: nothing here waits for it. */
    suspend fun openPage(url: String): Boolean = open(url) { }

    private suspend fun open(url: String, onOpen: () -> Unit): Boolean = try {
        val activity = front.filterNotNull().first()
        onOpen()
        CustomTabsIntent.Builder()
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
            .setBookmarksButtonEnabled(false)
            .setDownloadButtonEnabled(false)
            .build()
            .launchUrl(activity, url.toUri())
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** The sign-in is over, whatever came of it. */
    fun browserDone(): Unit = SignInWait.stop(context)

    /** The browser's tab is above our window in the same task; this takes it away. */
    fun returnToFront(): Unit = context.startActivity(
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    )
}
