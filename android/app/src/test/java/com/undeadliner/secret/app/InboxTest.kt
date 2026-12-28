package com.undeadliner.secret.app

import com.undeadliner.secret.approval.StoredClient
import com.undeadliner.secret.approval.Waiting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InboxTest {
    private val old = Waiting.Unreadable("a", "Old", 1, "c", "")
    private val fresh = Waiting.NewComputer(StoredClient("b", "Fresh", "", 2, 0))

    @Test
    fun `the newest comes first, a computer like a request`() {
        assertEquals(listOf(fresh, old), Inbox(listOf(old, fresh)).newestFirst)
        assertEquals(2, Inbox(listOf(old, fresh)).toAnswer)
    }

    @Test
    fun `one that waits is opened at once, several are a list`() {
        assertEquals(old, Inbox(listOf(old)).only)
        assertNull(Inbox(listOf(old, fresh)).only)
        assertNull(Inbox().only)
    }
}
