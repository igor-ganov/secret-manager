package com.undeadliner.secret.signin

import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
)

data class HttpAnswer(val status: Int, val body: String)

/** One request; trouble on the way is an `IOException`. */
typealias Http = suspend (HttpRequest) -> HttpAnswer

private const val CONNECT_MS = 10_000
private const val READ_MS = 30_000

fun formOf(fields: Map<String, String>): String = formOf(fields.toList())

/** A name may be there more than once. */
fun formOf(fields: List<Pair<String, String>>): String =
    fields.joinToString("&") { (name, value) -> "${URLEncoder.encode(name, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}" }

private fun HttpURLConnection.send(request: HttpRequest): HttpAnswer {
    requestMethod = request.method
    instanceFollowRedirects = false
    useCaches = false
    connectTimeout = CONNECT_MS
    readTimeout = READ_MS
    request.headers.forEach(::setRequestProperty)
    request.body?.encodeToByteArray()?.let { bytes ->
        doOutput = true
        /* A body that is streamed cannot be sent again behind our back: a refresh token must not be shown twice. */
        setFixedLengthStreamingMode(bytes.size)
        outputStream.use { it.write(bytes) }
    }
    val status = responseCode
    val stream = if (status < HttpURLConnection.HTTP_BAD_REQUEST) inputStream else errorStream
    return HttpAnswer(status, stream?.use { it.readBytes().decodeToString() }.orEmpty())
}

val platformHttp: Http = { request ->
    withContext(Dispatchers.IO) {
        val connection = URI(request.url).toURL().openConnection() as HttpURLConnection
        try {
            connection.send(request)
        } finally {
            connection.disconnect()
        }
    }
}
