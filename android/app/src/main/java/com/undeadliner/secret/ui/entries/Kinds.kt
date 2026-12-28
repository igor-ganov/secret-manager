package com.undeadliner.secret.ui.entries

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.vault.EntryKind

@StringRes
fun wordOf(kind: EntryKind): Int = when (kind) {
    EntryKind.Password -> R.string.kind_password
    EntryKind.Key -> R.string.kind_key
    EntryKind.File -> R.string.kind_file
    EntryKind.Note -> R.string.kind_note
}

@DrawableRes
fun iconOf(kind: EntryKind): Int = when (kind) {
    EntryKind.Password -> R.drawable.ic_password
    EntryKind.Key -> R.drawable.ic_key
    EntryKind.File -> R.drawable.ic_file
    EntryKind.Note -> R.drawable.ic_note
}

@Composable
fun groupName(group: String): String = shown(group).ifEmpty { stringResource(R.string.no_group) }
