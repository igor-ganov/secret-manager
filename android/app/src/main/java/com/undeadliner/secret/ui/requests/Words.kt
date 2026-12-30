package com.undeadliner.secret.ui.requests

import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.AgoUnit
import com.undeadliner.secret.approval.Answered
import com.undeadliner.secret.approval.Deed
import com.undeadliner.secret.approval.Field
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.agoOf
import com.undeadliner.secret.approval.areAllPasswords
import com.undeadliner.secret.approval.exactMatch
import com.undeadliner.secret.approval.hostOf
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.vault.OpenedEntry
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

@Composable
fun timeOf(at: Long): String = remember(at, LocalConfiguration.current) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at)) }

private const val TICK_MS = 20_000L

/** "3 minutes ago", in the words of the phone; it goes on while the page is open. */
@Composable
fun agoText(at: Long): String {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    val locale = LocalConfiguration.current.locales[0]
    val ago = agoOf(at, now) ?: return timeOf(at)
    val words = remember(locale) { RelativeDateTimeFormatter.getInstance(locale) }
    return if (ago.count == 0) stringResource(R.string.just_now) else words.format(ago.count.toDouble(), Direction.LAST, unitOf(ago.unit))
}

private fun unitOf(unit: AgoUnit): RelativeUnit = when (unit) {
    AgoUnit.Minutes -> RelativeUnit.MINUTES
    AgoUnit.Hours -> RelativeUnit.HOURS
    AgoUnit.Days -> RelativeUnit.DAYS
}

/** The question in one sentence. */
@Composable
fun headlineOf(waiting: Waiting, entries: List<OpenedEntry>): String {
    val who = shown(waiting.label)
    return when (waiting) {
        is Waiting.NewComputer -> stringResource(R.string.asks_connect, who)
        is Waiting.Unreadable -> stringResource(R.string.asks_unreadable, who)
        is Waiting.Question -> when (val action = waiting.ask.action) {
            is Action.Read -> pluralStringResource(if (areAllPasswords(action.names, entries)) R.plurals.asks_passwords else R.plurals.asks_entries, action.names.size, who, action.names.size)
            Action.ListNames -> stringResource(R.string.asks_names, who)
            is Action.Save -> stringResource(if (exactMatch(action.entry.name, entries) == null) R.string.asks_save else R.string.asks_change, who, shown(action.entry.name))
            is Action.SaveUnfit -> stringResource(R.string.asks_save, who, shown(action.name))
            is Action.SignIn -> if (action.services.isEmpty()) stringResource(R.string.asks_rights, who) else pluralStringResource(R.plurals.asks_sign_in, action.services.size, who, action.services.size)
            is Action.SignInUnfit -> stringResource(R.string.asks_rights, who)
            is Action.MemberLink -> stringResource(R.string.asks_link, who)
            is Action.Terminal -> stringResource(R.string.asks_terminal, who)
            Action.Unknown -> stringResource(R.string.asks_unknown, who)
        }
    }
}

/** What the badge on the computer says. */
@DrawableRes
fun badgeOf(waiting: Waiting, entries: List<OpenedEntry>): Int = when (waiting) {
    is Waiting.NewComputer -> R.drawable.ic_add
    is Waiting.Unreadable -> R.drawable.ic_warning
    is Waiting.Question -> when (val action = waiting.ask.action) {
        is Action.Read -> R.drawable.ic_key
        Action.ListNames -> R.drawable.ic_visible
        is Action.Save -> if (exactMatch(action.entry.name, entries) == null) R.drawable.ic_add else R.drawable.ic_edit
        is Action.SaveUnfit -> R.drawable.ic_warning
        is Action.SignIn -> R.drawable.ic_sign_in
        is Action.SignInUnfit -> R.drawable.ic_warning
        is Action.MemberLink -> R.drawable.ic_add
        is Action.Terminal -> R.drawable.ic_sign_in
        Action.Unknown -> R.drawable.ic_warning
    }
}

/** It can only be refused. */
fun isUnfit(waiting: Waiting): Boolean = waiting is Waiting.Unreadable || (waiting as? Waiting.Question)?.ask?.action.let { it is Action.SaveUnfit || it is Action.SignInUnfit || it == Action.Unknown }

@Composable
fun outcomeOf(answered: Answered): String {
    val given = answered.given.joinToString { shown(it) }
    val parts = if (!answered.isGranted) {
        listOf(stringResource(R.string.answered_no))
    } else {
        when (answered.deed) {
            Deed.Connect -> listOf(stringResource(R.string.answered_connected))
            Deed.ListNames -> listOf(stringResource(R.string.answered_list))
            Deed.Save -> listOf(stringResource(R.string.answered_saved, given))
            Deed.SignIn -> listOfNotNull(stringResource(R.string.answered_signed_in, (answered.permissions.map { permissionText(it) } + answered.given.map(::hostOf)).joinToString()), answered.hours.takeIf { it > 0 }?.let { stringResource(R.string.answered_for, hoursText(it)) })
            Deed.Terminal -> listOf(stringResource(R.string.answered_terminal))
            Deed.MemberLink -> listOf(stringResource(R.string.answered_link, given))
            Deed.Read, Deed.Unreadable -> listOfNotNull(given.ifEmpty { null }?.let { stringResource(R.string.answered_given, it) })
        }
    }
    val refused = (answered.refusedPermissions.map { permissionText(it) } + answered.refused.map { if (answered.deed == Deed.SignIn) hostOf(it) else shown(it) }).joinToString().ifEmpty { null }?.let { stringResource(R.string.answered_refused, it) }
    val unsure = stringResource(R.string.answered_unsure).takeIf { answered.isUnsure }
    return (parts + listOfNotNull(refused, unsure)).joinToString("\n")
}

@StringRes
fun labelOf(field: Field): Int = when (field) {
    Field.Name -> R.string.field_name
    Field.Kind -> R.string.field_kind
    Field.Value -> R.string.field_value
    Field.Description -> R.string.field_description
    Field.Group -> R.string.field_group
    Field.Login -> R.string.field_login
    Field.Address -> R.string.field_address
    Field.Expires -> R.string.field_expires
}

/** A label above its text, read by TalkBack as one. */
@Composable
fun Fact(@StringRes label: Int, text: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}
