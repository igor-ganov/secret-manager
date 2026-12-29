package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.MEMBERS_CLIENTS
import com.undeadliner.secret.approval.hostOf
import com.undeadliner.secret.approval.pathOf
import com.undeadliner.secret.ui.ChoiceChip

private const val HOURS_A_DAY = 24
private val LIFETIMES = listOf(1, 8, HOURS_A_DAY, 3 * HOURS_A_DAY, 7 * HOURS_A_DAY)

/** What the owner gives: he starts from everything that was asked, and may leave out what he likes and change the time (AP-6.9, AP-6.11). */
class SignInChoice(val chosen: Action.SignIn, val isOpen: Boolean, val onChange: (Action.SignIn) -> Unit)

private fun List<String>.with(one: String, isGiven: Boolean, asked: List<String>): List<String> = asked.filter { if (it == one) isGiven else it in this }

/** The rights first, in the colour of a warning, then the services, the time, and what will happen and what will not. */
@Composable
fun SignInParts(asked: Action.SignIn, choice: SignInChoice, modifier: Modifier = Modifier) {
    val chosen = choice.chosen
    val permissions = asked.permissions.map<String, @Composable (Shape) -> Unit> { one ->
        { shape -> PermissionRow(one, one in chosen.permissions, choice.isOpen, shape) { choice.onChange(chosen.copy(permissions = chosen.permissions.with(one, it, asked.permissions))) } }
    }
    val services = asked.services.map<String, @Composable (Shape) -> Unit> { one ->
        { shape -> ServiceRow(one, one in chosen.services, choice.isOpen, shape) { choice.onChange(chosen.copy(services = chosen.services.with(one, it, asked.services))) } }
    }
    Column(modifier) {
        Docked(permissions + services + { shape -> LifetimePart(asked.hours, chosen.hours, choice.isOpen, shape) { choice.onChange(chosen.copy(hours = it)) } }, Modifier.padding(bottom = 8.dp))
        asked.machine?.let { TellingRow(R.drawable.ic_computer, stringResource(R.string.sign_in_first), stringResource(R.string.sign_in_first_text)) }
        TellingRow(R.drawable.ic_fingerprint, stringResource(R.string.sign_in_next), stringResource(R.string.sign_in_next_text))
        TellingRow(R.drawable.ic_lock, stringResource(R.string.sign_in_own), stringResource(R.string.sign_in_own_text))
    }
}

@Composable
private fun PermissionRow(permission: String, isGiven: Boolean, isEnabled: Boolean, shape: Shape, onGive: (Boolean) -> Unit) {
    SwitchRow(R.drawable.ic_warning, isGiven, isEnabled, shape, onGive, isAlarming = true) {
        TwoLines(permissionText(permission), stringResource(R.string.permission_more), it)
    }
}

@Composable
private fun ServiceRow(service: String, isGiven: Boolean, isEnabled: Boolean, shape: Shape, onGive: (Boolean) -> Unit) {
    SwitchRow(R.drawable.ic_service, isGiven, isEnabled, shape, onGive) { TwoLines(hostOf(service), pathOf(service), it) }
}

@Composable
private fun TwoLines(title: String, text: String?, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = LocalContentColor.current) }
    }
}

/** How long the access lasts. What was asked is always one of the choices, and is named when the owner takes another one. */
@Composable
private fun LifetimePart(asked: Int, chosen: Int, isEnabled: Boolean, shape: Shape, onChoose: (Int) -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp, 12.dp)) {
            Text(stringResource(R.string.lifetime), Modifier.semantics { heading() }, style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(if (asked == chosen) R.string.lifetime_as_asked else R.string.lifetime_asked, hoursText(asked)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (LIFETIMES + asked).distinct().sorted().forEach { hours -> ChoiceChip(hoursText(hours), hours == chosen) { if (isEnabled) onChoose(hours) } }
            }
        }
    }
}

/** Hours up to a day, then days and the hours left over. */
@Composable
fun hoursText(hours: Int): String {
    val days = hours / HOURS_A_DAY
    val rest = hours % HOURS_A_DAY
    val inDays = if (hours > HOURS_A_DAY) pluralStringResource(R.plurals.days, days, days) else null
    val inHours = if (hours <= HOURS_A_DAY) pluralStringResource(R.plurals.hours, hours, hours) else if (rest > 0) pluralStringResource(R.plurals.hours, rest, rest) else null
    return listOfNotNull(inDays, inHours).joinToString(" ")
}

/** A right in the owner's words; one this version does not know keeps its name. */
@Composable
fun permissionText(permission: String): String = if (permission == MEMBERS_CLIENTS) stringResource(R.string.permission_members_clients) else permission
