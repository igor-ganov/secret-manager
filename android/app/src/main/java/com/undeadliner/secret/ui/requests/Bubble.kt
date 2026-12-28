package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R

private val TAIL_HEIGHT = 12.dp
private val TAIL_HALF = 14.dp
private val CORNER = 24.dp

/** The tail in the middle of the upper edge points at the computer above. */
private fun bubbleShape(density: Density): Shape = with(density) {
    val height = TAIL_HEIGHT.toPx()
    val half = TAIL_HALF.toPx()
    val corner = CORNER.toPx()
    /* The tail goes a little into the bubble and turns the same way round, or a line shows between them. */
    val root = height + 2.dp.toPx()
    GenericShape { size, _ ->
        val middle = size.width / 2
        addRoundRect(RoundRect(Rect(0f, height, size.width, size.height), CornerRadius(corner)))
        moveTo(middle + half, root)
        cubicTo(middle + half * 0.4f, height, middle + half * 0.2f, height * 0.4f, middle, 0f)
        cubicTo(middle - half * 0.2f, height * 0.4f, middle - half * 0.4f, height, middle - half, root)
        close()
    }
}

/** The computer's own words, and nothing of the application's inside. */
@Composable
fun ReasonBubble(computer: String, reason: String, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val shape = remember(density) { bubbleShape(density) }
    val spoken = stringResource(R.string.computer_says, computer, reason)
    Surface(modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            stringResource(R.string.quoted, reason),
            Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp + TAIL_HEIGHT, bottom = 16.dp).semantics { contentDescription = spoken },
            style = MaterialTheme.typography.titleLarge,
        )
    }
}
