package com.undeadliner.secret.ui.requests

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.Answered
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.RoundIcon

private val NODE = 32.dp
private val LINE = 2.dp
private val LINE_GAP = 4.dp

private class Mark(@DrawableRes val icon: Int, val container: Color)

@Composable
private fun markOf(answered: Answered): Mark = with(MaterialTheme.colorScheme) {
    when {
        answered.isUnsure -> Mark(R.drawable.ic_warning, tertiaryContainer)
        answered.isGranted -> Mark(R.drawable.ic_check, primary)
        else -> Mark(R.drawable.ic_close, errorContainer)
    }
}

/** One answer on the line of all answers; the words say the same as the mark. */
@Composable
fun AnsweredRow(answered: Answered, isLast: Boolean, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val mark = markOf(answered)
    val who = listOf(shown(answered.computer), shown(answered.program), agoText(answered.at)).filter(String::isNotEmpty).joinToString(", ")
    Row(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.drawBehind {
            if (!isLast) {
                val x = NODE.toPx() / 2
                drawLine(line, Offset(x, (NODE + LINE_GAP).toPx()), Offset(x, size.height - LINE_GAP.toPx()), LINE.toPx())
            }
        },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RoundIcon(mark.icon, size = NODE, container = mark.container)
        Column(Modifier.weight(1f).padding(top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(outcomeOf(answered), style = MaterialTheme.typography.bodyLarge)
            if (answered.reason.isNotEmpty()) {
                Text(stringResource(R.string.quoted, shown(answered.reason)), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(who, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
