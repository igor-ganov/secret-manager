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

/** Rights at the provider this version has words for. The owner cannot allow what he cannot read. */
const val MEMBERS_CLIENTS = "members.clients"
private val KNOWN_PERMISSIONS = setOf(MEMBERS_CLIENTS)
private const val MAX_PERMISSIONS = 10
private const val MAX_PERMISSION = 50
private val PERMISSION = Regex("[a-z]+(\\.[a-z]+)*")

fun isKnownPermission(name: String): Boolean = name in KNOWN_PERMISSIONS

fun arePermissions(names: List<String>): Boolean =
    names.size <= MAX_PERMISSIONS && names.toSet().size == names.size && names.all { it.length <= MAX_PERMISSION && PERMISSION.matches(it) }

const val MAX_HOURS = 168

private val REQUEST_ID = Regex("[A-Za-z0-9_-]{22}")

/** The id the program gave its request at the provider. */
fun isRequestId(text: String): Boolean = REQUEST_ID.matches(text)

/** At most 20 different addresses; one that is not right spoils them all, or the owner would allow less than he was asked for. */
fun areServices(texts: List<String>): Boolean = texts.size <= MAX_SERVICES && texts.toSet().size == texts.size && texts.all(::isServiceAddress)

/** As the owner reads it: every service is https, so that is left out. */
fun hostOf(service: String): String = service.removePrefix("https://").substringBefore('/')

/** `null` when the address is the host alone. */
fun pathOf(service: String): String? = service.removePrefix("https://").substringAfter('/', "").ifEmpty { null }?.let { "/$it" }
