package com.undeadliner.secret.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewerReleaseTest {
    private fun releases(vararg tags: String): String = tags.joinToString(",", "[", "]") { """{"tag_name":"$it","draft":false,"prerelease":false,"id":1}""" }

    @Test
    fun `the newest of this application, by number and not by text`() {
        assertEquals("0.10.0", newerVersion(releases("v2.0.0", "android-v0.9.0", "android-v0.10.0", "android-v0.2.0"), "0.2.0"))
        assertNull(newerVersion(releases("v2.0.0", "android-v0.2.0", "android-v0.1.1"), "0.2.0"))
    }

    @Test
    fun `drafts, odd tags and odd answers are no news`() {
        assertNull(newerVersion("""[{"tag_name":"android-v9.0.0","draft":true},{"tag_name":"android-v9.0.0","prerelease":true}]""", "0.2.0"))
        assertNull(newerVersion(releases("android-v9", "android-v9.0.0/../../evil", "android-v99999999999.0.0"), "0.2.0"))
        listOf("", "{}", "<html>").forEach { assertNull(newerVersion(it, "0.2.0")) }
        assertFalse(isNewer("0.2.0", "0.2.0"))
        assertTrue(isNewer("1.0.0", "0.99.99"))
    }
}
