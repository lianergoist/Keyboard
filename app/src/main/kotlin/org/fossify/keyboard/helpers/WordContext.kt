package org.fossify.keyboard.helpers

import android.util.Patterns

private const val MAX_WORD_LENGTH = 48

data class WordContext(val previousWord: String?, val currentWord: String)

fun isWordCharacter(char: Char) = char.isLetter() || char == '\'' || char == '\u2019'

internal fun isValidWord(word: String) = word.isNotBlank() && word.length <= MAX_WORD_LENGTH

/** Words are looked up case-insensitively. */
internal fun String.normalizeWord() = lowercase()

/**
 * Splits the text before the cursor into the word being typed and the word before it.
 * The previous word is only returned when it is separated from the current position by spaces,
 * so that suggestions don't continue across punctuation like "." or ",".
 */
fun getWordContext(textBeforeCursor: CharSequence): WordContext {
    var start = textBeforeCursor.length
    while (start > 0 && isWordCharacter(textBeforeCursor[start - 1])) {
        start--
    }
    val currentWord = textBeforeCursor.substring(start)

    var previousEnd = start
    while (previousEnd > 0 && textBeforeCursor[previousEnd - 1] == ' ') {
        previousEnd--
    }

    if (previousEnd == start) {
        return WordContext(null, currentWord)
    }

    var previousStart = previousEnd
    while (previousStart > 0 && isWordCharacter(textBeforeCursor[previousStart - 1])) {
        previousStart--
    }

    val previousWord = textBeforeCursor.substring(previousStart, previousEnd).takeIf { it.isNotEmpty() }
    return WordContext(previousWord, currentWord)
}

/** @return the text after the last whitespace, e.g. a partly typed email address */
fun getTokenBeforeCursor(textBeforeCursor: CharSequence): String {
    val start = textBeforeCursor.indexOfLast { it.isWhitespace() } + 1
    return textBeforeCursor.substring(start)
}

fun isEmailAddress(text: String) = Patterns.EMAIL_ADDRESS.matcher(text).matches()

/** Matches the suggestion's case to what the user has typed so far. */
fun matchCase(suggestion: String, typed: String): String {
    return when {
        typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> suggestion.uppercase()
        typed.firstOrNull()?.isUpperCase() == true -> suggestion.replaceFirstChar { it.uppercase() }
        else -> suggestion
    }
}
