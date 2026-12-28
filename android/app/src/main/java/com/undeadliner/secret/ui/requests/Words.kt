package com.undeadliner.secret.ui.requests

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.approval.Answered
import com.undeadliner.secret.approval.Deed
import com.undeadliner.secret.approval.Field
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.shown
import java.text.DateFormat
import java.util.Date

@Composable
fun timeOf(at: Long): String = remember(at) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at)) }

/** One line that tells the requests of a list apart. */
@Composable
fun subjectOf(waiting: Waiting): String = when (waiting) {
    is Waiting.NewComputer -> stringResource(R.string.wants_connect)
    is Waiting.Unreadable -> stringResource(R.string.wants_unreadable)
    is Waiting.Question -> when (val action = waiting.ask.action) {
        is Action.Read -> action.names.joinToString { shown(it) }
        Action.ListNames -> stringResource(R.string.wants_list)
        is Action.Save -> stringResource(R.string.wants_save, shown(action.entry.name))
    }
}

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
            Deed.Read, Deed.Unreadable -> listOfNotNull(given.ifEmpty { null }?.let { stringResource(R.string.answered_given, it) })
        }
    }
    val refused = answered.refused.joinToString { shown(it) }.ifEmpty { null }?.let { stringResource(R.string.answered_refused, it) }
    return (parts + listOfNotNull(refused)).joinToString("\n")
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

/** Digits to compare with another screen. */
@Composable
fun CodeToCompare(@StringRes label: Int, code: String, @StringRes hint: Int) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
            Text(code, style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace))
            Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
