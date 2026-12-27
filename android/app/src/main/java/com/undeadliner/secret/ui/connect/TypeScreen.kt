package com.undeadliner.secret.ui.connect

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn
import com.undeadliner.secret.ui.textOf

class TypeWords(@param:StringRes val title: Int, @param:StringRes val hint: Int, @param:StringRes val field: Int, val mistake: Notice)

/** One secret typed or pasted. It is shown as typed, because a mistake in it has to be found by eye. */
@Composable
fun <T : Any> TypeScreen(words: TypeWords, parse: (String) -> T?, onDone: (T) -> Unit, onBack: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var isWrong by remember { mutableStateOf(false) }
    Page(stringResource(words.title), onBack) { inner ->
        ScrollingColumn(inner) {
            Text(stringResource(words.hint), style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; isWrong = false },
                label = { Text(stringResource(words.field)) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                isError = isWrong,
                supportingText = if (isWrong) ({ Text(stringResource(textOf(words.mistake))) }) else null,
                /* The password kind keeps the keyboard from learning what is typed. */
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { parse(text)?.let(onDone) ?: run { isWrong = true } },
                enabled = text.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.connect_continue)) }
        }
    }
}
