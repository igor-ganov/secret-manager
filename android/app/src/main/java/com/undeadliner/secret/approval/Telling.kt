package com.undeadliner.secret.approval

import com.undeadliner.secret.vault.EntryKind
import com.undeadliner.secret.vault.OpenedEntry

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 60 * MINUTE_MS
private const val DAY_MS = 24 * HOUR_MS
private const val DAYS_TOLD = 7

enum class AgoUnit(val millis: Long) { Minutes(MINUTE_MS), Hours(HOUR_MS), Days(DAY_MS) }

/** Zero minutes is "just now". */
data class Ago(val count: Int, val unit: AgoUnit)

/** How long ago in the largest unit that has passed whole; `null` when only the date says it. Clocks differ: the future is now. */
fun agoOf(at: Long, now: Long): Ago? {
    val passed = (now - at).coerceAtLeast(0)
    val unit = AgoUnit.entries.lastOrNull { passed >= it.millis } ?: AgoUnit.Minutes
    return Ago((passed / unit.millis).toInt(), unit).takeIf { passed < DAYS_TOLD * DAY_MS }
}

/** A name without a match may be anything, so it is not called a password. */
fun areAllPasswords(names: List<String>, entries: List<OpenedEntry>): Boolean =
    names.all { exactMatch(it, entries)?.entry?.kind == EntryKind.Password }
