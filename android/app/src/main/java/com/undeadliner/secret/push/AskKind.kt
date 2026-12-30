package com.undeadliner.secret.push

/** The one word the server sends (vault-approval design §5): enough for the title of the notification, and nothing about the content. */
enum class AskKind { Request, Computer, Terminal }

private val WORDS = mapOf("connect" to AskKind.Computer, "terminal" to AskKind.Terminal)

fun askKindOf(message: ByteArray): AskKind = WORDS.entries.find { message.contentEquals(it.key.encodeToByteArray()) }?.value ?: AskKind.Request
