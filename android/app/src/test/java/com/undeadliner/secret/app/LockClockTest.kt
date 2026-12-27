package com.undeadliner.secret.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockClockTest {
    private var now = 5_000L
    private val clock = LockClock { now }

    @Test
    fun `counts only the time away from the screen`() {
        now += 1_000_000
        assertNull(clock.leftMs(60_000))
        assertFalse(clock.isDue(60_000))
        clock.hidden()
        assertEquals(60_000L, clock.leftMs(60_000))
        now += 59_999
        assertFalse(clock.isDue(60_000))
        clock.hidden()
        now += 1
        assertTrue(clock.isDue(60_000))
        assertEquals(0L, clock.leftMs(60_000))
        clock.shown()
        assertFalse(clock.isDue(60_000))
    }
}
