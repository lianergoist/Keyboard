package org.fossify.keyboard.helpers

import android.database.sqlite.SQLiteDatabase

/** Stores what was learned from typing. Runs on the calling thread. */
class LearnedWords(private val database: WordSuggestionsDatabase) {
    /** Remembers that [word] was typed after [previousWord]. */
    fun addWord(previousWord: String?, word: String) {
        database.writableDatabase.inTransaction { db ->
            val storedWord = getStoredForm(db, word)
            db.execSQL(
                "INSERT OR IGNORE INTO words (word, word_lower) VALUES (?, ?)",
                arrayOf(storedWord, storedWord.normalizeWord())
            )
            db.execSQL("UPDATE words SET user_count = user_count + 1 WHERE word = ?", arrayOf(storedWord))

            if (previousWord != null) {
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
    }

    fun addEmailAddress(address: String) {
        database.writableDatabase.inTransaction { db ->
            db.execSQL(
                "INSERT OR IGNORE INTO addresses (address, address_lower) VALUES (?, ?)",
                arrayOf(address, address.normalizeWord())
            )
            db.execSQL("UPDATE addresses SET user_count = user_count + 1 WHERE address = ?", arrayOf(address))
        }
    }

    /** Stops suggesting [word], whether it comes from the word list or was learned from typing. */
    fun removeWord(word: String) {
        database.writableDatabase.execSQL(
            "INSERT OR IGNORE INTO removed_words (word_lower) VALUES (?)",
            arrayOf(word.normalizeWord())
        )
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
}
