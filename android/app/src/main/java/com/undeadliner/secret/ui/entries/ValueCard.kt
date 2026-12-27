package com.undeadliner.secret.ui.entries

import android.content.ContentResolver
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.undeadliner.secret.R
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.vault.EntryValue
import com.undeadliner.secret.vault.VaultEntry
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DOTS = "••••••••••••"
private val UNSAFE_IN_NAMES = Regex("""[\\/:*?"<>|\p{Cntrl}]""")
private val BUTTON = Modifier.heightIn(min = 48.dp)

/** The secret itself: hidden until asked for, or a file that can only be saved. */
@Composable
fun ValueCard(entry: VaultEntry, onCopy: (String) -> Unit) {
    val text = remember(entry.value) { entry.value.text() }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.field_value), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (text == null) FileValue(entry) else TextValue(text, onCopy)
        }
    }
}

@Composable
private fun News(text: String) {
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun TextValue(text: String, onCopy: (String) -> Unit) {
    var isShown by remember(text) { mutableStateOf(false) }
    var isCopied by remember(text) { mutableStateOf(false) }
    val hidden = stringResource(R.string.value_hidden)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isShown = false }
    Text(
        text = if (isShown) text else DOTS,
        style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = if (isShown) Modifier else Modifier.semantics { contentDescription = hidden },
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onCopy(text); isCopied = true }, modifier = BUTTON) {
            Glyph(R.drawable.ic_copy, Modifier.padding(end = 8.dp).size(20.dp))
            Text(stringResource(R.string.copy))
        }
        FilledTonalButton(onClick = { isShown = !isShown }, modifier = BUTTON) {
            Glyph(if (isShown) R.drawable.ic_hidden else R.drawable.ic_visible, Modifier.padding(end = 8.dp).size(20.dp))
            Text(stringResource(if (isShown) R.string.hide else R.string.show))
        }
    }
    if (isCopied) {
        News(stringResource(R.string.copied))
    }
}

@Composable
fun sizeOf(value: EntryValue): String = Formatter.formatShortFileSize(LocalContext.current, value.size.toLong())

private suspend fun ContentResolver.save(value: EntryValue, to: Uri): Boolean = withContext(Dispatchers.IO) {
    try {
        openOutputStream(to, "wt")?.use { it.write(value.bytes()) } != null
    } catch (_: IOException) {
        false
    }
}

@Composable
private fun FileValue(entry: VaultEntry) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var isSaved by remember(entry) { mutableStateOf<Boolean?>(null) }
    val picker = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { chosen ->
        chosen?.let { scope.launch { isSaved = resolver.save(entry.value, it) } }
    }
    Text(stringResource(R.string.value_file, sizeOf(entry.value)), style = MaterialTheme.typography.titleMedium)
    Button(onClick = { isSaved = null; picker.launch(entry.name.replace(UNSAFE_IN_NAMES, "_")) }, modifier = BUTTON) {
        Glyph(R.drawable.ic_download, Modifier.padding(end = 8.dp).size(20.dp))
        Text(stringResource(R.string.save_file))
    }
    isSaved?.let { News(stringResource(if (it) R.string.file_saved else R.string.file_not_saved)) }
}
