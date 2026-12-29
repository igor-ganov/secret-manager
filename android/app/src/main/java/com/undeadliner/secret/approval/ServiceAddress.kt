package com.undeadliner.secret.approval

private const val MAX_SERVICES = 20
private const val MAX_ADDRESS = 200

private const val LABEL = "[a-z0-9](?:[a-z0-9-]*[a-z0-9])?"

/** The same expression as in service-address.ts. A narrow form on purpose: the owner reads all of it, and nothing in it means something else. */
private val ADDRESS = Regex("""https://$LABEL(?:\.$LABEL)+(?:/(?!\.{1,2}(?:/|$))[A-Za-z0-9._~-]+)*""")

private val CHALLENGE = Regex("[A-Za-z0-9_-]{43}")

fun isServiceAddress(text: String): Boolean = text.length <= MAX_ADDRESS && ADDRESS.matches(text)

/** The S256 challenge of RFC 7636. */
fun isCodeChallenge(text: String): Boolean = CHALLENGE.matches(text)

/** 1 to 20 different addresses; one that is not right spoils them all, or the owner would allow less than he was asked for. */
fun areServices(texts: List<String>): Boolean = texts.size in 1..MAX_SERVICES && texts.toSet().size == texts.size && texts.all(::isServiceAddress)

/** As the owner reads it: every service is https, so that is left out. */
fun hostOf(service: String): String = service.removePrefix("https://").substringBefore('/')

/** `null` when the address is the host alone. */
fun pathOf(service: String): String? = service.removePrefix("https://").substringAfter('/', "").ifEmpty { null }?.let { "/$it" }
