package com.undeadliner.secret.vault

import java.security.SecureRandom

data class PasswordRecipe(val length: Int = 20, val letters: Boolean = true, val digits: Boolean = true, val symbols: Boolean = true)

/* Without 0 O 1 l I, which look alike when a password is typed from a screen. */
private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
private const val DIGITS = "23456789"
private const val SYMBOLS = "!#$%&*+-=?@_"

private val random = SecureRandom()

private fun alphabetsOf(recipe: PasswordRecipe): List<String> = listOfNotNull(
    UPPER.takeIf { recipe.letters },
    LOWER.takeIf { recipe.letters },
    DIGITS.takeIf { recipe.digits },
    SYMBOLS.takeIf { recipe.symbols },
)

/**
 * Every character is drawn evenly; a draw that misses one of the asked kinds is thrown away whole, which keeps the rest
 * even too. An empty recipe gives letters.
 */
fun createPassword(recipe: PasswordRecipe): String {
    val alphabets = alphabetsOf(recipe).ifEmpty { listOf(UPPER, LOWER) }
    val characters = alphabets.joinToString("")
    return generateSequence { String(CharArray(maxOf(recipe.length, alphabets.size)) { characters[random.nextInt(characters.length)] }) }
        .first { password -> alphabets.all { alphabet -> password.any(alphabet::contains) } }
}
