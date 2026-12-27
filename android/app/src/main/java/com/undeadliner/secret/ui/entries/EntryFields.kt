package com.undeadliner.secret.ui.entries

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.EntryForm
import com.undeadliner.secret.app.FormProblem
import com.undeadliner.secret.ui.ChoiceChip
import com.undeadliner.secret.ui.IconAction
import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.EntryValue

private val SENTENCES = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
private val EXACT = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email)
private val ADDRESS = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)

/* The password kind keeps the keyboard from learning what is typed. */
private val SECRET = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password)

@Composable
fun EntryFields(form: EntryForm, groups: List<String>, problems: Set<FormProblem>, kept: EntryValue?, onChange: (EntryForm) -> Unit) {
    Line(R.string.field_name, form.name, SENTENCES, problem = R.string.problem_name.takeIf { FormProblem.NoName in problems }) { onChange(form.copy(name = it)) }
    Kinds(form.kind) { onChange(form.copy(kind = it)) }
    Line(R.string.field_login, form.login, EXACT) { onChange(form.copy(login = it)) }
    if (form.value == null) {
        Text(stringResource(R.string.value_file_kept, sizeOf(kept ?: EntryValue(ByteArray(0)))), style = MaterialTheme.typography.bodyLarge)
    } else {
        ValueField(form.value, problems) { onChange(form.copy(value = it)) }
        if (form.kind == EntryKind.Password) {
            PasswordGenerator { onChange(form.copy(value = it)) }
        }
    }
    Line(R.string.field_group, form.group, SENTENCES) { onChange(form.copy(group = it)) }
    GroupSuggestions(groups - form.group) { onChange(form.copy(group = it)) }
    Line(R.string.field_description, form.description, SENTENCES, isLong = true, hint = R.string.field_description_hint) { onChange(form.copy(description = it)) }
    Line(R.string.field_address, form.address, ADDRESS) { onChange(form.copy(address = it)) }
    Line(R.string.field_expires, form.expires, EXACT, hint = R.string.field_expires_hint) { onChange(form.copy(expires = it)) }
}

@Composable
private fun Line(
    @StringRes label: Int,
    text: String,
    keyboard: KeyboardOptions,
    isLong: Boolean = false,
    @StringRes hint: Int? = null,
    @StringRes problem: Int? = null,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        supportingText = (problem ?: hint)?.let { { Text(stringResource(it)) } },
        isError = problem != null,
        keyboardOptions = keyboard,
        singleLine = !isLong,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Kinds(chosen: EntryKind, onChoose: (EntryKind) -> Unit) {
    Column {
        Text(stringResource(R.string.field_kind), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EntryKind.entries.forEach { kind ->
                ChoiceChip(stringResource(wordOf(kind)), kind == chosen) { onChoose(kind) }
            }
        }
    }
}

@Composable
private fun GroupSuggestions(groups: List<String>, onChoose: (String) -> Unit) {
    if (groups.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEach { group -> SuggestionChip(onClick = { onChoose(group) }, label = { Text(group, maxLines = 1) }) }
        }
    }
}

@Composable
private fun ValueField(text: String, problems: Set<FormProblem>, onChange: (String) -> Unit) {
    var isShown by remember { mutableStateOf(false) }
    val problem = when {
        FormProblem.NoValue in problems -> R.string.problem_value
        FormProblem.TooLarge in problems -> R.string.problem_size
        else -> null
    }
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.field_value)) },
        supportingText = problem?.let { { Text(stringResource(it)) } },
        isError = problem != null,
        visualTransformation = if (isShown) VisualTransformation.None else PasswordVisualTransformation(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = SECRET,
        trailingIcon = {
            IconAction(if (isShown) R.drawable.ic_hidden else R.drawable.ic_visible, stringResource(if (isShown) R.string.hide else R.string.show)) { isShown = !isShown }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
