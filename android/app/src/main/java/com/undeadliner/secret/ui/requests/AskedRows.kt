package com.undeadliner.secret.ui.requests

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.IconAction
import com.undeadliner.secret.ui.RoundIcon
import com.undeadliner.secret.ui.entries.iconOf
import com.undeadliner.secret.vault.VaultEntry

private const val CHECK_IN_MS = 200
private const val CHECK_OUT_MS = 90

/** An entry that can be given, as the vault shows it. The whole row is the switch; [onChoose] is there when the owner has picked it himself. */
@Composable
fun GiveRow(asked: String, entry: VaultEntry, isGiven: Boolean, isEnabled: Boolean, shape: Shape, onGive: (Boolean) -> Unit, onChoose: (() -> Unit)?) {
    val choose: (@Composable () -> Unit)? = onChoose?.let { { IconAction(R.drawable.ic_edit, stringResource(R.string.request_choose_other), isEnabled, it) } }
    SwitchRow(iconOf(entry.kind), isGiven, isEnabled, shape, onGive, after = choose) { EntryWords(asked, entry, isGiven, it) }
}

/** One thing the owner gives or leaves out: the whole row is the switch. [isAlarming]: it is more than the others. */
@Composable
fun SwitchRow(
    @DrawableRes icon: Int,
    isGiven: Boolean,
    isEnabled: Boolean,
    shape: Shape,
    onGive: (Boolean) -> Unit,
    isAlarming: Boolean = false,
    after: (@Composable () -> Unit)? = null,
    words: @Composable (Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val given = if (isAlarming) colors.errorContainer else colors.primaryContainer
    val container by animateColorAsState(if (isGiven) given else colors.surfaceContainer, tween(CHECK_IN_MS), label = "row")
    val haptic = LocalHapticFeedback.current
    val toggle = { isOn: Boolean ->
        haptic.performHapticFeedback(if (isOn) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        onGive(isOn)
    }
    Surface(
        Modifier.fillMaxWidth(),
        shape = shape,
        color = container,
        contentColor = contentColorFor(if (isGiven) given else colors.surfaceContainer),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).toggleable(isGiven, enabled = isEnabled, role = Role.Checkbox, onValueChange = toggle).heightIn(min = ROW_HEIGHT).padding(16.dp, 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CheckIcon(icon, isGiven, if (isAlarming) colors.error else colors.primary)
                words(Modifier.weight(1f))
            }
            after?.invoke()
        }
    }
}

/** The picture turns into a tick. */
@Composable
private fun CheckIcon(@DrawableRes icon: Int, isGiven: Boolean, color: Color) {
    AnimatedContent(
        isGiven,
        transitionSpec = {
            (scaleIn(tween(CHECK_IN_MS), 0.6f) + fadeIn(tween(CHECK_IN_MS))) togetherWith (scaleOut(tween(CHECK_OUT_MS), 0.6f) + fadeOut(tween(CHECK_OUT_MS)))
        },
        label = "check",
    ) { isOn ->
        if (isOn) RoundIcon(R.drawable.ic_check, container = color) else RoundIcon(icon)
    }
}

@Composable
private fun EntryWords(asked: String, entry: VaultEntry, isGiven: Boolean, modifier: Modifier) {
    val quiet = if (isGiven) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Text(shown(entry.name), style = MaterialTheme.typography.bodyLarge)
        listOf(entry.login.orEmpty(), entry.description).map(::shown).filter(String::isNotEmpty).forEach {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (entry.name != asked) {
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(R.drawable.ic_warning, Modifier.size(16.dp))
                Text(stringResource(R.string.request_asked_for, shown(asked)), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** No entry has exactly this name: only the owner knows which one is meant. */
@Composable
fun ChooseRow(asked: String, isEnabled: Boolean, shape: Shape, onChoose: () -> Unit) {
    Surface(onClick = onChoose, enabled = isEnabled, modifier = Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(Modifier.heightIn(min = ROW_HEIGHT).padding(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_search, container = MaterialTheme.colorScheme.surface)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.request_choose), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.request_no_match, shown(asked)), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
