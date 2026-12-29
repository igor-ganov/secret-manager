package com.undeadliner.secret.ui.requests

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.LinkWish
import com.undeadliner.secret.approval.Twin
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.RoundIcon

private const val MS = 1000L

/** What the page knows about the request at the provider. */
sealed interface LinkLook {
    data object Loading : LinkLook

    /** The provider did not answer; trying again may help. */
    data object Failed : LinkLook

    /** The provider does not know the request, or not any more: there is nothing to allow. */
    data object Gone : LinkLook
    data class Known(val wish: LinkWish) : LinkLook
}

/** Whose link it is and what it opens, in the provider's words; then what will happen and what will not (AP-7.2), or [onAnother] (AP-7.6). */
@Composable
fun LinkParts(look: LinkLook, onRetry: () -> Unit, onAnother: (() -> Unit)?, modifier: Modifier = Modifier) {
    when (look) {
        LinkLook.Loading -> CircularProgressIndicator(modifier)
        LinkLook.Failed -> Column(modifier) {
            Docked(listOf { WarningPart(stringResource(R.string.link_unknown), it) })
            TextButton(onRetry) { Text(stringResource(R.string.link_retry)) }
        }
        LinkLook.Gone -> Docked(listOf { WarningPart(stringResource(R.string.link_gone), it) }, modifier)
        is LinkLook.Known -> KnownLink(look.wish, onAnother, modifier)
    }
}

@Composable
private fun KnownLink(wish: LinkWish, onAnother: (() -> Unit)?, modifier: Modifier) {
    val member = shown(wish.member)
    // Right under the name: it tells this member from another of the same name, so it must not be below the fold.
    val twin = wish.twin?.let<Twin, @Composable (Shape) -> Unit> { one -> { WarningPart(twinText(one), it) } }
    val parts = listOfNotNull<@Composable (Shape) -> Unit>(
        { FactPart(R.drawable.ic_person, R.string.link_member, member, it) },
        twin,
        { FactPart(R.drawable.ic_service, R.string.link_app, shown(wish.app), it) },
        { FactPart(R.drawable.ic_computer, R.string.link_computer, shown(wish.computer), it) },
        { WarningPart(stringResource(R.string.link_warning, member), it) },
    )
    Column(modifier) {
        Docked(parts, Modifier.padding(bottom = 8.dp))
        wish.made?.takeIf { wish.isMade }?.let {
            TellingRow(R.drawable.ic_check, stringResource(R.string.link_made, timeOf(it.at * MS)), stringResource(if (wish.canMake) R.string.link_made_again else R.string.link_made_over))
        }
        onAnother?.let { TextButton(it) { Text(stringResource(R.string.link_another)) } }
        if (wish.canMake && !wish.isMade) {
            TellingRow(R.drawable.ic_fingerprint, stringResource(R.string.link_next), stringResource(R.string.link_next_text))
            TellingRow(R.drawable.ic_lock, stringResource(R.string.link_once), pluralStringResource(R.plurals.link_once_text, wish.days, wish.days))
        }
    }
}

@Composable
private fun twinText(twin: Twin): String {
    val joined = timeOf(twin.joinedAt * MS)
    return twin.email?.let { stringResource(R.string.link_twin_email, joined, shown(it)) } ?: stringResource(R.string.link_twin, joined)
}

/** One fact of the provider: its label above, read by TalkBack as one. */
@Composable
private fun FactPart(@DrawableRes icon: Int, @StringRes label: Int, text: String, shape: Shape) {
    Surface(Modifier.fillMaxWidth(), shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.heightIn(min = ROW_HEIGHT).padding(16.dp, 12.dp).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundIcon(icon)
            Column(Modifier.weight(1f)) {
                Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
