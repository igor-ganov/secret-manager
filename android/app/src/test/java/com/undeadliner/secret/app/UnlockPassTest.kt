package com.undeadliner.secret.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockPassTest {
    private var now = 5_000L
    private val pass = UnlockPass { now }

    @Test
    fun `an unlock on the way to a request is the finger for one answer`() {
        assertFalse(pass.spend())
        pass.give()
        now += 60_000
        assertTrue(pass.spend())
        assertFalse(pass.spend())
    }

    @Test
    fun `it ends after a minute`() {
        pass.give()
        now += 60_001
        assertFalse(pass.spend())
        now -= 60_001
        assertFalse(pass.spend())
    }

    @Test
    fun `it ends with the first answer and with leaving the screen`() {
        pass.give()
        pass.drop()
        assertFalse(pass.spend())
    }
}
