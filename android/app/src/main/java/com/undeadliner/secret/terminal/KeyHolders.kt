package com.undeadliner.secret.terminal

import com.undeadliner.secret.approval.Action
import com.undeadliner.secret.vault.StoredKey

/**
 * Who stands in the way (AP-9.8). A program on a computer with the vault key could write this request itself, so there is none while
 * one holds it. The exception is a computer that says it trusts an owner already: the terminal's page compares that with the owner
 * himself and adds nothing that does not fit. To take the exception back, drop the first condition.
 */
fun inTheWay(action: Action.Terminal, holders: List<StoredKey>): List<StoredKey> = if (action.pinned != null) emptyList() else holders
