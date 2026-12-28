package com.undeadliner.secret.app

import com.undeadliner.secret.approval.Confirming

private const val PASS_MS = 60_000L
private val GIVING = setOf(Confirming.Grant, Confirming.GrantNames, Confirming.Connect)

/**
 * One finger, not two: an unlock on the way to a request is also the confirmation of the first answer after it, for a minute
 * (AP-3.4). In memory only. [now] has to go on while the phone sleeps.
 */
class UnlockPass(private val now: () -> Long) {
    private var givenAt: Long? = null

    fun give() {
        givenAt = now()
    }

    fun drop() {
        givenAt = null
    }

    /** `true` once. What changes the vault or takes something away always asks for a finger of its own. */
    fun spend(what: Confirming): Boolean = (what in GIVING && givenAt?.let { now() - it <= PASS_MS } ?: false).also { drop() }
}
