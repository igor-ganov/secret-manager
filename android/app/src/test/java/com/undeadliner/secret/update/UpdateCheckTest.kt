package com.undeadliner.secret.update

import com.undeadliner.secret.signin.Http
import com.undeadliner.secret.signin.HttpAnswer
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckTest {
    private var now = 0L
    private var looks = 0
    private var answer: () -> HttpAnswer = { HttpAnswer(200, """[{"tag_name":"android-v0.3.0"}]""") }
    private val http: Http = { looks += 1; answer() }
    private val check = UpdateCheck("https://releases.test", "0.2.0", http) { now }

    @Test
    fun `a failed look says nothing and is made again`() = runTest {
        val good = answer
        listOf<() -> HttpAnswer>({ throw IOException("offline") }, { HttpAnswer(403, "limit") }).forEach { bad ->
            answer = bad
            check.look()
            assertNull(check.version.value)
        }
        answer = good
        check.look()
        assertEquals("0.3.0", check.version.value)
        assertEquals(3, looks)
    }

    @Test
    fun `looks twice a day at most`() = runTest {
        check.look()
        now += 12 * 60 * 60_000L - 1
        check.look()
        assertEquals(1, looks)
        now += 1
        check.look()
        assertEquals(2, looks)
    }
}
