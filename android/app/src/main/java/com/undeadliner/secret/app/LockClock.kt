package com.undeadliner.secret.app

/** Time spent away from the screen. [now] has to go on while the phone sleeps. */
class LockClock(private val now: () -> Long) {
    private var hiddenAt: Long? = null

    fun hidden() {
        hiddenAt = hiddenAt ?: now()
    }

    fun shown() {
        hiddenAt = null
    }

    /** `null` while the application is on the screen. */
    fun leftMs(limitMs: Long): Long? = hiddenAt?.let { maxOf(0, it + limitMs - now()) }

    fun isDue(limitMs: Long): Boolean = leftMs(limitMs) == 0L
}
