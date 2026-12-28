package com.undeadliner.secret.app

import com.undeadliner.secret.approval.Confirming
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockPassTest {
    private var now = 5_000L
    private val pass = UnlockPass { now }

    @Test
    fun `an unlock on the way to a request is the finger for one answer`() {
        assertFalse(pass.spend(Confirming.Grant))
        pass.give()
        now += 60_000
        assertTrue(pass.spend(Confirming.Grant))
        assertFalse(pass.spend(Confirming.Grant))
    }

    @Test
    fun `it ends after a minute`() {
        pass.give()
        now += 60_001
        assertFalse(pass.spend(Confirming.Grant))
        now -= 60_001
        assertFalse(pass.spend(Confirming.Grant))
    }

    @Test
    fun `it ends with the first answer and with leaving the screen`() {
        pass.give()
        pass.drop()
        assertFalse(pass.spend(Confirming.Grant))
    }

    @Test
    fun `it is for giving to a computer only, never for a change`() {
        pass.give()
        listOf(Confirming.Save, Confirming.Disconnect).forEach { assertFalse(pass.spend(it)) }
        listOf(Confirming.Grant, Confirming.GrantNames, Confirming.Connect).forEach {
            pass.give()
            assertTrue(pass.spend(it))
        }
    }
}
