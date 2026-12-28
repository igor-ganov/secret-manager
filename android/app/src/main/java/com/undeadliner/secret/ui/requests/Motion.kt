package com.undeadliner.secret.ui.requests

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

private const val STEP_MS = 60
private const val RISE_MS = 260
private const val LAST_STEP = 6
private const val WHOLE_MS = STEP_MS * LAST_STEP + RISE_MS
private val RISE = 16.dp
private val SOFT_LANDING = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/** One clock for a page: its parts come in one after another, once. Compose stops the clock where animations are turned off in the phone. */
@Stable
class Entrance {
    private val clock = Animatable(0f)

    suspend fun play() {
        clock.animateTo(WHOLE_MS.toFloat(), tween(WHOLE_MS, easing = LinearEasing))
    }

    fun shareOf(step: Int): Float =
        SOFT_LANDING.transform(((clock.value - STEP_MS * step.coerceAtMost(LAST_STEP)) / RISE_MS).coerceIn(0f, 1f))
}

@Composable
fun rememberEntrance(): Entrance = remember { Entrance() }.also { entrance -> LaunchedEffect(entrance) { entrance.play() } }

fun Modifier.entering(entrance: Entrance, step: Int): Modifier = graphicsLayer {
    val share = entrance.shareOf(step)
    alpha = share
    translationY = (1 - share) * RISE.toPx()
}
