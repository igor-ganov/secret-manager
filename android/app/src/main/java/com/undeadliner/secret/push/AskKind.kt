package com.undeadliner.secret.push

/** The one word the server sends (vault-approval design §5): enough for the title of the notification, and nothing about the content. */
enum class AskKind { Request, Computer }

private const val CONNECT = "connect"

fun askKindOf(message: ByteArray): AskKind = if (message.contentEquals(CONNECT.encodeToByteArray())) AskKind.Computer else AskKind.Request
