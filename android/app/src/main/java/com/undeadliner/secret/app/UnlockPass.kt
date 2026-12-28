package com.undeadliner.secret.app

private const val PASS_MS = 60_000L

/**
 * One finger, not two: an unlock on the way to a request is also the confirmation of the first answer after it, for a minute
 * (AP-3.4). [now] has to go on while the phone sleeps.
 */
class UnlockPass(private val now: () -> Long) {
    private var givenAt: Long? = null

    fun give() {
        givenAt = now()
    }

    fun drop() {
        givenAt = null
    }

    /** `true` once. */
    fun spend(): Boolean = (givenAt?.let { now() - it <= PASS_MS } ?: false).also { drop() }
}
