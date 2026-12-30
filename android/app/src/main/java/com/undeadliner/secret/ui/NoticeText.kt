package com.undeadliner.secret.ui

import androidx.annotation.StringRes
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice

@StringRes
fun textOf(notice: Notice): Int = when (notice) {
    Notice.SignInRefused -> R.string.notice_sign_in_refused
    Notice.SignInTimedOut -> R.string.notice_sign_in_timed_out
    Notice.SignInNeeded -> R.string.notice_sign_in_needed
    Notice.WrongAccount -> R.string.notice_wrong_account
    Notice.NoBrowser -> R.string.notice_no_browser
    Notice.Offline -> R.string.notice_offline
    Notice.ServerTrouble -> R.string.notice_server_trouble
    Notice.Busy -> R.string.notice_busy
    Notice.NoScreenLock -> R.string.notice_no_screen_lock
    Notice.OwnerRefused -> R.string.notice_owner_refused
    Notice.KeyLost -> R.string.notice_key_lost
    Notice.KeyTrouble -> R.string.notice_key_trouble
    Notice.NotACode -> R.string.notice_not_a_code
    Notice.CodeUsed -> R.string.notice_code_used
    Notice.WrongKey -> R.string.notice_wrong_key
    Notice.NotAKey -> R.string.notice_not_a_key
    Notice.NotVerified -> R.string.notice_not_verified
    Notice.NotForThisPhone -> R.string.notice_not_for_this_phone
    Notice.Removed -> R.string.notice_removed
    Notice.NoVault -> R.string.notice_no_vault
    Notice.Unreadable -> R.string.notice_unreadable
    Notice.RolledBack -> R.string.notice_rolled_back
    Notice.Tampered -> R.string.notice_tampered
    Notice.NameTaken -> R.string.notice_name_taken
    Notice.Gone -> R.string.notice_gone
    Notice.TooLarge -> R.string.notice_too_large
    Notice.NotSaved -> R.string.notice_not_saved
    Notice.NotStored -> R.string.notice_not_stored
    Notice.NotConfirmed -> R.string.notice_not_confirmed
    Notice.RequestEnded -> R.string.notice_request_ended
    Notice.BadComputerKey -> R.string.notice_bad_computer_key
    Notice.NameInUse -> R.string.notice_name_in_use
    Notice.TooManyComputers -> R.string.notice_too_many_computers
    Notice.NoRoom -> R.string.notice_no_room
    Notice.Changed -> R.string.notice_changed
    Notice.Covered -> R.string.notice_covered
    Notice.TerminalTimedOut -> R.string.notice_terminal_timed_out
    Notice.NotYet -> R.string.notice_not_yet
}
