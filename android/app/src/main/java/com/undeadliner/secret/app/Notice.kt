package com.undeadliner.secret.app

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import com.undeadliner.secret.approval.NameInUse
import com.undeadliner.secret.approval.NoRoomForAnswer
import com.undeadliner.secret.approval.TooManyComputers
import com.undeadliner.secret.crypto.VaultKeyWiped
import com.undeadliner.secret.pairing.ConnectFailure
import com.undeadliner.secret.vault.NotTheOwner
import com.undeadliner.secret.vault.Refusal
import com.undeadliner.secret.vault.SignInNeeded
import com.undeadliner.secret.vault.StopReason
import com.undeadliner.secret.vault.UpdateOutcome
import com.undeadliner.secret.vault.VaultHttpError
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException

/** Everything the application may have to tell the owner; the words are in the string resources. */
enum class Notice {
    SignInRefused, SignInTimedOut, SignInNeeded, WrongAccount, NoBrowser,
    Offline, ServerTrouble, Busy,
    NoScreenLock, OwnerRefused, KeyLost, KeyTrouble,
    NotACode, CodeUsed, WrongKey, NotAKey, NotVerified, NotForThisPhone, Removed,
    NoVault, Unreadable, RolledBack, Tampered,
    NameTaken, Gone, TooLarge, NotSaved, NotStored,
    NotConfirmed, RequestEnded, BadComputerKey,
    NameInUse, TooManyComputers, NoRoom, Changed, NotYet, Covered, TerminalTimedOut,
}

/** The phone's key does not exist any more: the screen lock was removed. */
class DeviceKeyLost : GeneralSecurityException("The key of this phone is gone.")

fun noticeOf(why: Refusal): Notice = when (why) {
    Refusal.NoVault -> Notice.NoVault
    Refusal.Unreadable -> Notice.Unreadable
    Refusal.RolledBack -> Notice.RolledBack
    Refusal.Tampered -> Notice.Tampered
}

fun noticeOf(why: StopReason): Notice = when (why) {
    StopReason.NameTaken -> Notice.NameTaken
    StopReason.Gone -> Notice.Gone
    StopReason.TooLarge -> Notice.TooLarge
    StopReason.Changed -> Notice.Changed
}

/** `null` when the change is saved. */
fun noticeOf(outcome: UpdateOutcome): Notice? = when (outcome) {
    is UpdateOutcome.Saved -> null
    is UpdateOutcome.Stopped -> noticeOf(outcome.why)
    is UpdateOutcome.Refused -> noticeOf(outcome.why)
    UpdateOutcome.Busy -> Notice.Busy
    UpdateOutcome.NotVerified -> Notice.NotStored
}

fun noticeOf(why: ConnectFailure): Notice = when (why) {
    ConnectFailure.CodeUsed -> Notice.CodeUsed
    ConnectFailure.WrongKey -> Notice.WrongKey
    ConnectFailure.OwnerRefused -> Notice.OwnerRefused
    ConnectFailure.NotVerified -> Notice.NotVerified
    ConnectFailure.NotForThisPhone -> Notice.NotForThisPhone
    is ConnectFailure.Vault -> noticeOf(why.why)
}

private fun keyNoticeOf(error: Throwable): Notice {
    val causes = generateSequence(error, Throwable::cause).toList()
    return when {
        causes.any { it is KeyPermanentlyInvalidatedException || it is DeviceKeyLost } -> Notice.KeyLost
        causes.any { it is UserNotAuthenticatedException } -> Notice.OwnerRefused
        else -> Notice.KeyTrouble
    }
}

/** `null` for an error nobody expected: that one is a defect and is not hidden. */
fun noticeOf(error: Exception): Notice? = when (error) {
    is SignInNeeded -> Notice.SignInNeeded
    is NotTheOwner -> Notice.WrongAccount
    is VaultHttpError -> Notice.ServerTrouble
    is NameInUse -> Notice.NameInUse
    is TooManyComputers -> Notice.TooManyComputers
    is NoRoomForAnswer -> Notice.NoRoom
    is IOException -> Notice.Offline
    is GeneralSecurityException, is ProviderException -> keyNoticeOf(error)
    is VaultKeyWiped -> Notice.OwnerRefused
    else -> null
}

sealed interface Attempt<out T> {
    data class Done<T>(val value: T) : Attempt<T>
    data class Failed(val notice: Notice) : Attempt<Nothing>
}

inline fun <T> attempt(work: () -> T): Attempt<T> = try {
    Attempt.Done(work())
} catch (error: Exception) {
    Attempt.Failed(noticeOf(error) ?: throw error)
}
