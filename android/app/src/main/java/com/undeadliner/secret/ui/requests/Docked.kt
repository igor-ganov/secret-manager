package com.undeadliner.secret.ui.requests

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.RoundIcon

/** Between the parts of one object. */
val DOCK_GAP = 2.dp
val ROW_HEIGHT = 72.dp
private val OUTER = 24.dp
private val INNER = 4.dp

/** Rows that belong together are one object: round outside, almost straight where they meet. */
fun dockedShape(at: Int, count: Int): Shape {
    val top = if (at == 0) OUTER else INNER
    val bottom = if (at == count - 1) OUTER else INNER
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** Parts of one object, each told its own shape. */
@Composable
fun Docked(parts: List<@Composable (Shape) -> Unit>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DOCK_GAP)) {
        parts.forEachIndexed { at, part -> part(dockedShape(at, parts.size)) }
    }
}

/** What the application itself says about the request, in the look of a row of the vault. */
@Composable
fun TellingRow(@DrawableRes icon: Int, title: String, text: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT).padding(vertical = 8.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundIcon(icon)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** A warning of the application as one part of the object it is about. */
@Composable
fun WarningPart(text: String, shape: Shape, color: Color = MaterialTheme.colorScheme.tertiaryContainer) {
    Surface(Modifier.fillMaxWidth(), shape = shape, color = color) {
        Row(Modifier.padding(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(R.drawable.ic_warning, Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
