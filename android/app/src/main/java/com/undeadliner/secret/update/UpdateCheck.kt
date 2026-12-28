package com.undeadliner.secret.update

import com.undeadliner.secret.signin.Http
import com.undeadliner.secret.signin.HttpRequest
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val EVERY_MS = 12 * 60 * 60_000L

/* GitHub wants a name; the platform's own one would tell the model of the phone. */
private val HEADERS = mapOf("accept" to "application/vnd.github+json", "user-agent" to "secret-android")

/** Looks for a newer version twice a day at most, and says nothing when it cannot. */
class UpdateCheck(private val url: String, private val current: String, private val http: Http, private val now: () -> Long) {
    private val newer = MutableStateFlow<String?>(null)
    private var checkedAt: Long? = null

    val version: StateFlow<String?> = newer.asStateFlow()

    suspend fun look() {
        if (checkedAt?.let { now() - it < EVERY_MS } == true) {
            return
        }
        try {
            val answer = http(HttpRequest("GET", url, HEADERS))
            if (answer.status == 200) {
                checkedAt = now()
                newer.value = newerVersion(answer.body, current)
            }
        } catch (_: IOException) {
            /* No network: the next opening looks again. */
        }
    }
}
