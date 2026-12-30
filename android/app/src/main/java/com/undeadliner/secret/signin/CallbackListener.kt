package com.undeadliner.secret.signin

import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred

private const val PATH = "/callback"
private const val BACKLOG = 8
private const val READ_MS = 10_000
private const val CLOSE_MS = 1_000L
private const val MAX_HEADERS = 100
private val REQUEST_LINE = Regex("""GET ([^? ]+)\?(\S*) HTTP/1\.[01]""")

private fun decoded(text: String): String = try {
    URLDecoder.decode(text, "UTF-8")
} catch (_: IllegalArgumentException) {
    text
}

/** The fields of a form as they stand in an address. */
fun fieldsOf(query: String): List<Pair<String, String>> = query.split("&").filter(String::isNotEmpty).map { pair ->
    decoded(pair.substringBefore('=')) to decoded(pair.substringAfter('=', ""))
}

/** The fields of a sign-in's answer; `null` for any other request. */
private fun answerOf(requestLine: String?): List<Pair<String, String>>? = requestLine
    ?.let(REQUEST_LINE::matchEntire)
    ?.destructured
    ?.let { (path, query) -> fieldsOf(query).takeIf { fields -> path == PATH && fields.any { it.first == "state" } } }

/** What the browser shows at the end. The [link] opens the application when it may not come to the front by itself. */
data class BrowserPage(val message: String, val button: String, val link: String)

private fun htmlOf(page: BrowserPage): String =
    """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>Secret</title>
<style>:root{color-scheme:light dark}body{font:1.25rem system-ui;margin:3rem 1.5rem}
a{display:block;padding:1rem;border-radius:2rem;background:#1d4ed8;color:#fff;text-align:center;text-decoration:none}</style></head>
<body><p>${page.message}</p><a href="${page.link}">${page.button}</a></body></html>"""

private fun responseOf(status: String, body: String): ByteArray = listOf(
    "HTTP/1.1 $status",
    "content-type: text/html; charset=utf-8",
    "content-length: ${body.encodeToByteArray().size}",
    "cache-control: no-store",
    "referrer-policy: no-referrer",
    "connection: close",
    "",
    body,
).joinToString("\r\n").encodeToByteArray()

/**
 * Listens on this phone only, on a random port, for one sign-in. The browser is the one who asks. What the caller does not accept does
 * not count: any application on the phone can reach the port.
 */
class CallbackListener(private val page: BrowserPage, private val accepts: (List<Pair<String, String>>) -> Boolean = { true }) : Closeable {
    private val server = ServerSocket(0, BACKLOG, InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)))
    private val received = CompletableDeferred<List<Pair<String, String>>>()

    val port: Int = server.localPort

    private val accepting = thread(isDaemon = true, name = "sign-in") { acceptAll() }

    suspend fun answer(): List<Pair<String, String>> = received.await()

    /* Until the waiting thread has left, Linux still lets a connection in. */
    override fun close() {
        server.close()
        accepting.join(CLOSE_MS)
    }

    /* Browsers open spare connections and stay silent on them, so every connection is read by itself. */
    private fun acceptAll() {
        try {
            while (true) {
                val socket = server.accept()
                thread(isDaemon = true, name = "sign-in answer") { serve(socket) }
            }
        } catch (_: IOException) {
            /* Closed: the sign-in is over. */
        }
    }

    private fun serve(socket: Socket) {
        try {
            socket.use {
                it.soTimeout = READ_MS
                val answer = answerOf(requestLineOf(it.getInputStream().bufferedReader()))?.takeIf(accepts)
                val response = if (answer == null) responseOf("404 Not Found", "") else responseOf("200 OK", htmlOf(page))
                it.getOutputStream().write(response)
                answer?.let(received::complete)
            }
        } catch (_: IOException) {
            /* The browser went away or said nothing. */
        }
    }

    /** Reads the headers too: closing on unread input would reset the connection before the page arrives. */
    private fun requestLineOf(reader: BufferedReader): String? =
        generateSequence(reader::readLine).takeWhile(String::isNotEmpty).take(MAX_HEADERS).toList().firstOrNull()
}
