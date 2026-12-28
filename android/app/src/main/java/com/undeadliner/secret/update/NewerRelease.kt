package com.undeadliner.secret.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

private const val PREFIX = "android-v"
private val VERSION = Regex("""\d{1,6}(\.\d{1,6}){2}""")
private val json = Json { ignoreUnknownKeys = true }

@Serializable
private data class Release(@SerialName("tag_name") val tag: String, val draft: Boolean = false, val prerelease: Boolean = false)

private fun numbersOf(version: String): List<Int>? = version.takeIf(VERSION::matches)?.split('.')?.map(String::toInt)

fun isNewer(version: String, than: String): Boolean {
    val (theirs, mine) = (numbersOf(version) ?: return false) to (numbersOf(than) ?: return false)
    return theirs.zip(mine).firstOrNull { (one, other) -> one != other }?.let { (one, other) -> one > other } ?: false
}

/** The newest version among GitHub's [releases] that is newer than [current]; the console's own releases are passed over. */
fun newerVersion(releases: String, current: String): String? = try {
    json.decodeFromString<List<Release>>(releases)
        .filter { it.tag.startsWith(PREFIX) && !it.draft && !it.prerelease }
        .map { it.tag.removePrefix(PREFIX) }
        .filter { isNewer(it, current) }
        .reduceOrNull { best, one -> if (isNewer(one, best)) one else best }
} catch (_: SerializationException) {
    null
}

/** Made from the version, not taken from the answer: the button can only lead to this repository. */
fun pageOf(repository: String, version: String): String = "https://github.com/$repository/releases/tag/$PREFIX$version"
