package com.undeadliner.secret.ui.entries

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.ui.ChoiceChip
import com.undeadliner.secret.vault.PasswordRecipe
import com.undeadliner.secret.vault.createPassword
import kotlin.math.roundToInt

private val LENGTHS = 8f..64f

@Composable
fun PasswordGenerator(onPassword: (String) -> Unit) {
    var recipe by remember { mutableStateOf(PasswordRecipe()) }
    val length = stringResource(R.string.generator_length, recipe.length)
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.generator), style = MaterialTheme.typography.titleSmall)
            Text(length, style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = recipe.length.toFloat(),
                onValueChange = { recipe = recipe.copy(length = it.roundToInt()) },
                valueRange = LENGTHS,
                modifier = Modifier.semantics { contentDescription = length },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Part(R.string.generator_letters, recipe.letters) { recipe = recipe.copy(letters = it) }
                Part(R.string.generator_digits, recipe.digits) { recipe = recipe.copy(digits = it) }
                Part(R.string.generator_symbols, recipe.symbols) { recipe = recipe.copy(symbols = it) }
            }
            FilledTonalButton(
                onClick = { onPassword(createPassword(recipe)) },
                enabled = recipe.letters || recipe.digits || recipe.symbols,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.generate)) }
        }
    }
}

@Composable
private fun Part(label: Int, isOn: Boolean, onChange: (Boolean) -> Unit) {
    ChoiceChip(stringResource(label), isOn) { onChange(!isOn) }
}
