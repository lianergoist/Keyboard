package org.fossify.keyboard.helpers

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.fossify.keyboard.helpers.WordSuggestionsDatabase.Companion.MIN_USER_COUNT_TO_SUGGEST

/**
 * Ranks suggestions from the word list frequencies, word pairs and what was learned from typing.
 */
class SuggestionFinder(private val database: WordSuggestionsDatabase) {
    companion object {
        private const val CANDIDATE_LIMIT = 30
        private const val BIGRAM_CANDIDATE_LIMIT = 50
        private const val PREDICTION_LIMIT = 200
        private const val MAX_COUNTED_USES = 20
        private const val USER_COUNT_WEIGHT = 10
        private const val BIGRAM_BONUS = 80
        private const val BIGRAM_USER_COUNT_WEIGHT = 15
        private const val PREDICTED_WORD_FREQUENCY_DIVISOR = 2

        // a known word, or one learned often enough
        private const val IS_SUGGESTIBLE = "(from_dictionary = 1 OR user_count >= $MIN_USER_COUNT_TO_SUGGEST)"
        private const val IS_SUGGESTIBLE_BIGRAM =
            "(b.from_dictionary = 1 OR b.user_count >= $MIN_USER_COUNT_TO_SUGGEST)"

        // words and addresses the user removed from the suggestions
        private const val NOT_REMOVED = "NOT IN (SELECT word_lower FROM removed_words)"
    }

    /**
     * @param previousWord the word before the current one, used for next-word predictions
     * @param prefix the part of the current word typed so far, empty to predict the next word
     */
    fun find(previousWord: String?, prefix: String, limit: Int): List<String> {
        val db = database.readableDatabase
        val prev = previousWord?.takeIf { isValidWord(it) }?.normalizeWord()
        val scores = HashMap<String, Int>()

        if (prefix.isEmpty()) {
            if (prev != null) {
                addPredictions(db, prev, scores)
            }
        } else {
            addCompletions(db, prefix.normalizeWord(), scores)
            if (prev != null) {
                addPairCompletions(db, prev, prefix.normalizeWord(), scores)
            }
        }

        val ranked = scores.entries
            .sortedByDescending { it.value }
            .map { it.key }
            .distinctBy { it.normalizeWord() }
            .take(limit)

        // like other keyboards, always offer the typed word itself when it is a known word
        val typedWord = if (prefix.isEmpty()) null else findKnownWord(db, prefix)
        return if (typedWord == null || ranked.any { it.normalizeWord() == typedWord.normalizeWord() }) {
            ranked
        } else {
            (ranked.take(1) + typedWord + ranked.drop(1)).take(limit)
        }
    }

    /** Email addresses learned from typing that start with [prefix], most used first. */
    fun findAddresses(prefix: String, limit: Int): List<String> {
        val lower = prefix.normalizeWord()
        val query = "SELECT address FROM addresses WHERE address_lower >= ? AND address_lower < ? " +
            "AND user_count >= $MIN_USER_COUNT_TO_SUGGEST AND address_lower $NOT_REMOVED " +
            "ORDER BY user_count DESC LIMIT $limit"
        val addresses = ArrayList<String>()
        database.readableDatabase.rawQuery(query, arrayOf(lower, lower.prefixUpperBound())).forEachRow { cursor ->
            addresses.add(cursor.getString(0))
        }
        return addresses
    }

    private fun addPredictions(db: SQLiteDatabase, prev: String, scores: HashMap<String, Int>) {
        val query = "SELECT b.next, b.freq, b.user_count, IFNULL(w.freq, 0) AS word_freq " +
            "FROM bigrams b LEFT JOIN words w ON w.word = b.next " +
            "WHERE b.prev = ? AND $IS_SUGGESTIBLE_BIGRAM AND b.next_lower $NOT_REMOVED LIMIT $PREDICTION_LIMIT"
        db.rawQuery(query, arrayOf(prev)).forEachRow { cursor ->
            val wordFrequency = cursor.getInt(cursor.getColumnIndexOrThrow("word_freq"))
            val score = BIGRAM_BONUS + cursor.getInt(1) +
                cursor.getInt(2).coerceAtMost(MAX_COUNTED_USES) * BIGRAM_USER_COUNT_WEIGHT +
                wordFrequency / PREDICTED_WORD_FREQUENCY_DIVISOR
            scores.addCandidate(cursor.getString(0), score)
        }
    }

    private fun addCompletions(db: SQLiteDatabase, prefix: String, scores: HashMap<String, Int>) {
        val query = "SELECT word, freq, user_count FROM words " +
            "WHERE word_lower >= ? AND word_lower < ? AND $IS_SUGGESTIBLE AND word_lower $NOT_REMOVED " +
            "ORDER BY freq + MIN(user_count, $MAX_COUNTED_USES) * $USER_COUNT_WEIGHT DESC LIMIT $CANDIDATE_LIMIT"
        db.rawQuery(query, arrayOf(prefix, prefix.prefixUpperBound())).forEachRow { cursor ->
            val score = cursor.getInt(1) + cursor.getInt(2).coerceAtMost(MAX_COUNTED_USES) * USER_COUNT_WEIGHT
            scores.addCandidate(cursor.getString(0), score)
        }
    }

    /** Words that often follow the previous word and match what was typed get a bonus. */
    private fun addPairCompletions(db: SQLiteDatabase, prev: String, prefix: String, scores: HashMap<String, Int>) {
        val query = "SELECT b.next, b.user_count, IFNULL(w.freq, 0) " +
            "FROM bigrams b LEFT JOIN words w ON w.word = b.next " +
            "WHERE b.prev = ? AND b.next_lower >= ? AND b.next_lower < ? AND $IS_SUGGESTIBLE_BIGRAM " +
            "AND b.next_lower $NOT_REMOVED " +
            "LIMIT $BIGRAM_CANDIDATE_LIMIT"
        db.rawQuery(query, arrayOf(prev, prefix, prefix.prefixUpperBound())).forEachRow { cursor ->
            val score = cursor.getInt(2) + BIGRAM_BONUS +
                cursor.getInt(1).coerceAtMost(MAX_COUNTED_USES) * BIGRAM_USER_COUNT_WEIGHT
            scores.addCandidate(cursor.getString(0), score)
        }
    }

    private fun findKnownWord(db: SQLiteDatabase, word: String): String? {
        val query = "SELECT word FROM words WHERE word_lower = ? AND $IS_SUGGESTIBLE AND word_lower $NOT_REMOVED " +
            "ORDER BY freq + user_count DESC LIMIT 1"
        db.rawQuery(query, arrayOf(word.normalizeWord())).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }
}

/** All strings starting with this one sort below the returned value. */
private fun String.prefixUpperBound() = this + '\uFFFF'

private fun HashMap<String, Int>.addCandidate(word: String, score: Int) {
    val existing = get(word)
    if (existing == null || score > existing) {
        put(word, score)
    }
}

private inline fun Cursor.forEachRow(action: (Cursor) -> Unit) {
    use {
        while (moveToNext()) {
            action(this)
        }
    }
}
