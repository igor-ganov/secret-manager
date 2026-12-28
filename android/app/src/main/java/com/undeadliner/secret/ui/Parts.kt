package com.undeadliner.secret.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice

val SCREEN_PADDING = 16.dp
val READABLE_WIDTH = 640.dp

@Composable
fun Glyph(@DrawableRes icon: Int, modifier: Modifier = Modifier) {
    Icon(painterResource(icon), contentDescription = null, modifier = modifier)
}

private const val GLYPH_SHARE = 0.6f

/** The round picture of a thing, as in the list of the vault. */
@Composable
fun RoundIcon(
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    container: Color = MaterialTheme.colorScheme.secondaryContainer,
) {
    Surface(modifier.size(size), shape = CircleShape, color = container) {
        Box(contentAlignment = Alignment.Center) { Glyph(icon, Modifier.size(size * GLYPH_SHARE)) }
    }
}

/** A button of 48 dp with a picture; [label] is what TalkBack says. */
@Composable
fun IconAction(@DrawableRes icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(painterResource(icon), contentDescription = label)
    }
}

@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    floating: @Composable () -> Unit = {},
    bottom: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = Modifier.semantics { paneTitle = title },
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { onBack?.let { IconAction(R.drawable.ic_back, stringResource(R.string.back), onClick = it) } },
                actions = actions,
            )
        },
        floatingActionButton = floating,
        bottomBar = bottom,
        content = content,
    )
}

/** A page of one scrolling column that is not wider than a comfortable line. */
@Composable
fun ScrollingColumn(inner: PaddingValues, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(inner).consumeWindowInsets(inner).imePadding().padding(SCREEN_PADDING),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = READABLE_WIDTH).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
    }
}

@Composable
fun Section(title: String) {
    Text(title, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun Section(@StringRes title: Int): Unit = Section(stringResource(title))

/** Says something important, on the screen and by TalkBack. */
@Composable
fun Banner(
    text: String,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.errorContainer,
    @DrawableRes icon: Int = R.drawable.ic_warning,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = container) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (actionLabel == null) 12.dp else 4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Glyph(icon, Modifier.size(24.dp))
                Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
            }
            actionLabel?.let {
                TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End)) { Text(it, color = MaterialTheme.colorScheme.onSurface) }
            }
        }
    }
}

/** A choice that shows by a tick, and not by colour only, that it is on. */
@Composable
fun ChoiceChip(label: String, isChosen: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = isChosen,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        leadingIcon = if (isChosen) ({ Glyph(R.drawable.ic_check, Modifier.size(18.dp)) }) else null,
    )
}

@Composable
fun NoticeBanner(notice: Notice?) {
    notice?.let { Banner(stringResource(textOf(it))) }
}

@Composable
fun ConfirmDialog(title: String, text: String, @StringRes yes: Int, @StringRes no: Int, onYes: () -> Unit, onNo: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNo,
        title = { Text(title) },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = onYes) { Text(stringResource(yes)) } },
        dismissButton = { TextButton(onClick = onNo) { Text(stringResource(no)) } },
    )
}
