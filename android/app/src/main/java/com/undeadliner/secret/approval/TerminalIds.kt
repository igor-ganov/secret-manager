package com.undeadliner.secret.approval

private val ID = Regex("[A-Za-z0-9_-]{1,64}")
private val HASH = Regex("[0-9a-f]{64}")

/** How the terminal writes a computer, an account or a device. */
fun isTerminalId(text: String): Boolean = ID.matches(text)

/** A key or a SHA-256, in hexadecimal. */
fun isHash(text: String): Boolean = HASH.matches(text)
