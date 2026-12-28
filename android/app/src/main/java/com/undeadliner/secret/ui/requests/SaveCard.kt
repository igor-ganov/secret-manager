package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.Field
import com.undeadliner.secret.approval.FieldChange
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.RoundIcon
import com.undeadliner.secret.ui.entries.iconOf
import com.undeadliner.secret.ui.entries.wordOf
import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.VaultEntry

/* Always the same number: how long the value is stays a secret too. */
private const val DOTS = 8

/** What a save does to the vault, as one object. [current] is `null` for a new entry. */
class SaveLook(val wanted: VaultEntry, val current: VaultEntry?, val changes: List<FieldChange>, val similar: List<String>) {
    val isReplacing: Boolean = current != null && changes.any { it.field == Field.Value }
}

/** The entry as the vault shows it, with only the parts that become different below it: before, crossed out, and after. */
@Composable
fun SaveCard(look: SaveLook, modifier: Modifier = Modifier) {
    val parts = buildList<@Composable (Shape) -> Unit> {
        if (look.isReplacing) {
            add { WarningPart(stringResource(R.string.request_will_replace, shown(look.wanted.name)), it, MaterialTheme.colorScheme.errorContainer) }
        }
        add { SavedEntry(look, it) }
        look.changes.filterNot { look.current == null && it.field in IN_HEADER }.forEach { change -> add { ChangePart(change, look.wanted.kind, look.current == null, it) } }
        if (look.similar.isNotEmpty()) {
            add { WarningPart(stringResource(R.string.request_similar, look.similar.joinToString { name -> shown(name) }), it) }
        }
    }
    Docked(parts, modifier)
}

/* A new entry shows these as the vault does: by its picture and under its name. */
private val IN_HEADER = setOf(Field.Kind, Field.Login, Field.Description)

@Composable
private fun SavedEntry(look: SaveLook, shape: Shape) {
    val entry = look.current ?: look.wanted
    val meaning = if (look.current == null) R.string.request_new_entry else if (look.changes.isEmpty()) R.string.request_same else R.string.request_replaces
    Surface(Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.heightIn(min = ROW_HEIGHT).padding(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(iconOf(entry.kind))
            Column(Modifier.weight(1f)) {
                Text(shown(entry.name), style = MaterialTheme.typography.bodyLarge)
                (listOf(entry.login.orEmpty(), entry.description).map(::shown).filter(String::isNotEmpty).takeIf { look.current == null }.orEmpty() + stringResource(meaning)).forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun textOf(change: FieldChange, text: String?): String = when (change.field) {
    Field.Kind -> EntryKind.entries.find { it.word == text }?.let { stringResource(wordOf(it)) }.orEmpty()
    else -> shown(text.orEmpty())
}

/** One changed part, marked by its colour and by a bar at its edge. TalkBack hears it as one sentence. */
@Composable
private fun ChangePart(change: FieldChange, kind: EntryKind, isNew: Boolean, shape: Shape) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(labelOf(change.field))
    val before = textOf(change, change.before)
    val after = if (change.field == Field.Kind) stringResource(wordOf(kind)) else textOf(change, change.after)
    val hidden = stringResource(if (isNew) R.string.request_value_new else R.string.request_value_replaced)
    val was = before.ifEmpty { null }?.let { stringResource(R.string.request_before, it) }
    val spoken = listOfNotNull(label, if (change.field == Field.Value) hidden else after, was).joinToString(". ")
    Surface(Modifier.fillMaxWidth(), shape = shape, color = if (isNew) colors.surfaceContainer else colors.primaryContainer) {
        Column(
            Modifier
                .drawBehind { if (!isNew) drawRect(colors.primary, size = Size(6.dp.toPx(), size.height)) }
                .padding(start = if (isNew) 72.dp else 24.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)
                .clearAndSetSemantics { contentDescription = spoken },
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = if (isNew) colors.onSurfaceVariant else colors.onPrimaryContainer)
            when {
                change.field == Field.Value && isNew -> Dots(isFilled = true)
                change.field == Field.Value -> BeforeAfter({ Dots(isFilled = false) }, { Dots(isFilled = true) })
                before.isEmpty() -> After(after)
                else -> BeforeAfter({ Text(before, style = MaterialTheme.typography.bodyLarge, textDecoration = TextDecoration.LineThrough) }, { After(after) })
            }
        }
    }
}

@Composable
private fun After(text: String): Unit = Text(text, style = MaterialTheme.typography.titleMedium)

/** In one line where both fit, below each other where they do not. */
@Composable
private fun BeforeAfter(before: @Composable () -> Unit, after: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        before()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(R.drawable.ic_forward, Modifier.size(20.dp))
            after()
        }
    }
}

@Composable
private fun Dots(isFilled: Boolean) {
    val color = LocalContentColor.current
    Row(Modifier.heightIn(min = 24.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(DOTS) {
            Box(Modifier.size(9.dp).run { if (isFilled) background(color, CircleShape) else border(1.5.dp, color, CircleShape) })
        }
    }
}
