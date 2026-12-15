package org.fossify.keyboard.helpers

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Offline word suggestions based on a user-provided AOSP word list and on words learned from typing.
 * Everything is stored in a local database and never leaves the device.
 */
class WordSuggestions private constructor(context: Context) {
    companion object {
        const val MAX_SUGGESTIONS = 3
        const val WORDLISTS_URL = "https://codeberg.org/Helium314/aosp-dictionaries/src/branch/main/wordlists"

        @Volatile
        private var instance: WordSuggestions? = null

        fun getInstance(context: Context): WordSuggestions {
            return instance ?: synchronized(this) {
                instance ?: WordSuggestions(context.applicationContext).also { instance = it }
            }
        }
    }

    private val database = WordSuggestionsDatabase(context)
    private val finder = SuggestionFinder(database)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val latestRequest = AtomicInteger()

    /**
     * Looks up suggestions off the main thread. Only the result of the latest request is delivered,
     * so fast typing never shows stale suggestions.
     */
    fun getSuggestions(previousWord: String?, prefix: String, callback: (List<String>) -> Unit) {
        val requestId = latestRequest.incrementAndGet()
        executor.execute {
            val words = try {
                finder.find(previousWord, prefix, MAX_SUGGESTIONS)
            } catch (ignored: SQLException) {
                emptyList()
            }

            mainHandler.post {
                if (requestId == latestRequest.get()) {
                    callback(words)
                }
            }
        }
    }

    fun cancelPendingSuggestions() {
        latestRequest.incrementAndGet()
    }

    /** Remembers that [word] was typed after [previousWord]. */
    fun learn(previousWord: String?, word: String) {
        if (!isLearnableWord(word)) {
            return
        }

        executor.execute {
            try {
                database.writableDatabase.inTransaction { db -> storeLearnedWord(db, previousWord, word) }
            } catch (ignored: SQLException) {
                // learning is best effort, a failed write must never disturb typing
            }
        }
    }

    /** @see WordlistImporter.import */
    fun importWordlist(openStream: () -> InputStream, totalBytes: Long, onProgress: (Int) -> Unit): Int {
        return WordlistImporter(database).import(openStream, totalBytes, onProgress)
    }

    fun getWordlistInfo(): WordSuggestionsDatabase.WordlistInfo? = database.getWordlistInfo()

    fun clearLearnedWords() = database.clearLearnedWords()

    private fun storeLearnedWord(db: SQLiteDatabase, previousWord: String?, word: String) {
        val storedWord = getStoredForm(db, word)
        db.execSQL(
            "INSERT OR IGNORE INTO words (word, word_lower) VALUES (?, ?)",
            arrayOf(storedWord, storedWord.normalizeWord())
        )
        db.execSQL("UPDATE words SET user_count = user_count + 1 WHERE word = ?", arrayOf(storedWord))

        if (previousWord != null && isLearnableWord(previousWord)) {
            val prev = previousWord.normalizeWord()
            db.execSQL(
                "INSERT OR IGNORE INTO bigrams (prev, next, next_lower) VALUES (?, ?, ?)",
                arrayOf(prev, storedWord, storedWord.normalizeWord())
            )
            db.execSQL(
                "UPDATE bigrams SET user_count = user_count + 1 WHERE prev = ? AND next = ?",
                arrayOf(prev, storedWord)
            )
        }
    }

    /** Learn "The" at the start of a sentence as "the" when the lowercase form is already known. */
    private fun getStoredForm(db: SQLiteDatabase, word: String): String {
        val lowercase = word.normalizeWord()
        val isCapitalized = lowercase != word && word.drop(1) == word.drop(1).normalizeWord()
        if (!isCapitalized) {
            return word
        }

        db.rawQuery("SELECT 1 FROM words WHERE word = ?", arrayOf(lowercase)).use { cursor ->
            return if (cursor.moveToFirst()) lowercase else word
        }
    }

    private fun isLearnableWord(word: String): Boolean {
        return isValidWord(word) && word.any { it.isLetter() } && word.all { isWordCharacter(it) }
    }
}
