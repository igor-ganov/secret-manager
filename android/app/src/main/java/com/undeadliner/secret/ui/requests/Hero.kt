package com.undeadliner.secret.ui.requests

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.RoundIcon

private const val LARGE_TEXT = 1.5f
private const val RING_MS = 500

@Composable
fun isTextLarge(): Boolean = LocalDensity.current.fontScale >= LARGE_TEXT

/** The computer that asks, and on its edge what it wants; the badge ends as the answer. */
@Composable
fun ComputerHero(@DrawableRes badge: Int, modifier: Modifier = Modifier, stage: Stage = Stage.Asking, isAlarming: Boolean = false, size: Dp = if (isTextLarge()) 72.dp else 112.dp) {
    val colors = MaterialTheme.colorScheme
    val ring = remember { Animatable(0f) }
    LaunchedEffect(stage) { if (stage == Stage.Granted) ring.animateTo(1f, tween(RING_MS)) }
    val badgeSize = size * 0.36f
    Box(modifier.size(size)) {
        Box(
            Modifier.size(size).drawBehind {
                if (ring.value > 0f && ring.value < 1f) {
                    drawCircle(colors.primary, radius = this.size.minDimension / 2 * (1 + 0.3f * ring.value), alpha = 1 - ring.value, style = Stroke(4.dp.toPx()))
                }
            },
        ) {
            RoundIcon(R.drawable.ic_computer, size = size, container = colors.primaryContainer)
        }
        Box(Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).background(colors.surface, CircleShape).padding(3.dp)) {
            Badge(badge, stage, isAlarming, badgeSize)
        }
    }
}

@Composable
private fun Badge(@DrawableRes asking: Int, stage: Stage, isAlarming: Boolean, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when {
        stage == Stage.Refused -> colors.surfaceContainerHighest to colors.onSurface
        stage == Stage.Asking && isAlarming -> colors.errorContainer to colors.onErrorContainer
        else -> colors.primary to colors.onPrimary
    }
    val shownContainer by animateColorAsState(container, label = "badge")
    Box(Modifier.size(size).background(shownContainer, CircleShape), contentAlignment = Alignment.Center) {
        AnimatedContent(stage, transitionSpec = { (scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), 0.3f) + fadeIn()) togetherWith fadeOut(tween(90)) }, label = "answer") { now ->
            Icon(painterResource(now.icon ?: asking), contentDescription = null, Modifier.size(size * 0.55f), tint = content)
        }
    }
}

/** Under the hero: who asks for what, what is unusual about it, and quietly from which program and when. */
@Composable
fun HeroWords(headline: String, warning: String?, quiet: (@Composable () -> Unit)?) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(headline, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        warning?.let { WarningChip(it, Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.errorContainer) }
        quiet?.invoke()
    }
}

@Composable
fun WarningChip(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.tertiaryContainer) {
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = color) {
        Row(Modifier.heightIn(min = 32.dp).padding(12.dp, 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(R.drawable.ic_warning, Modifier.size(18.dp))
            Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** "Calls itself “Assistant”, 3 minutes ago": only the computer is proven, the name of the program is its word (AP-3.2). A press shows the exact time, TalkBack hears it at once. */
@Composable
fun QuietLine(program: String?, at: Long) {
    var isExact by remember { mutableStateOf(false) }
    val exact = timeOf(at)
    val spoken = listOfNotNull(program?.let { stringResource(R.string.spoken_program, it) }, stringResource(R.string.spoken_time, exact)).joinToString(". ")
    Text(
        listOfNotNull(program?.let { stringResource(R.string.program_says, it) }, if (isExact) exact else agoText(at)).joinToString(", "),
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = stringResource(R.string.show_exact_time)) { isExact = !isExact }
            .heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 12.dp)
            .semantics { contentDescription = spoken },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** Centres the hero in a column whose other parts are as wide as the page. */
@Composable
fun ColumnScope.PageHero(entrance: Entrance, @DrawableRes badge: Int, stage: Stage, isAlarming: Boolean = false) {
    ComputerHero(badge, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp).entering(entrance, 0), stage, isAlarming)
}

/** Something is on its way; TalkBack hears what. */
@Composable
fun Looking(@StringRes what: Int) {
    val label = stringResource(what)
    Column(Modifier.fillMaxWidth().padding(top = 72.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
        CircularProgressIndicator(Modifier.size(48.dp).semantics { contentDescription = label })
        Text(label, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
