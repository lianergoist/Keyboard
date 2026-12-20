package org.fossify.keyboard.helpers

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local storage for word suggestions. Words and word pairs (bigrams) either come from the loaded
 * word list (`from_dictionary = 1`) or were learned from typing (`user_count > 0`), or both.
 */
class WordSuggestionsDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    companion object {
        /** Learned words and pairs are only suggested once they have been typed this often. */
        const val MIN_USER_COUNT_TO_SUGGEST = 2

        private const val DB_NAME = "word_suggestions.db"
        private const val DB_VERSION = 3
        private const val VERSION_WITH_ADDRESSES = 2
        private const val VERSION_WITH_REMOVED_WORDS = 3
        private const val INFO_DESCRIPTION = "description"
        private const val INFO_WORD_COUNT = "word_count"
    }

    data class WordlistInfo(val description: String, val wordCount: Int)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE words (word TEXT PRIMARY KEY, word_lower TEXT NOT NULL, " +
                "freq INTEGER NOT NULL DEFAULT 0, user_count INTEGER NOT NULL DEFAULT 0, " +
                "from_dictionary INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE INDEX words_lower ON words(word_lower)")
        db.execSQL(
            "CREATE TABLE bigrams (prev TEXT NOT NULL, next TEXT NOT NULL, next_lower TEXT NOT NULL, " +
                "freq INTEGER NOT NULL DEFAULT 0, user_count INTEGER NOT NULL DEFAULT 0, " +
                "from_dictionary INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(prev, next))"
        )
        db.execSQL("CREATE TABLE info (key TEXT PRIMARY KEY, value TEXT)")
        createTablesAddedAfter(db, version = 1)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        createTablesAddedAfter(db, oldVersion)
    }

    private fun createTablesAddedAfter(db: SQLiteDatabase, version: Int) {
        // email addresses learned from typing, suggested once they have been typed a few times
        if (version < VERSION_WITH_ADDRESSES) {
            db.execSQL(
                "CREATE TABLE addresses (address TEXT PRIMARY KEY, address_lower TEXT NOT NULL, " +
                    "user_count INTEGER NOT NULL DEFAULT 0)"
            )
            db.execSQL("CREATE INDEX addresses_lower ON addresses(address_lower)")
        }

        // words and email addresses the user removed from the suggestions, in their normalized form. They are
        // kept when the word list is replaced or the learned words are cleared, so they never come back on their own
        if (version < VERSION_WITH_REMOVED_WORDS) {
            db.execSQL("CREATE TABLE removed_words (word_lower TEXT PRIMARY KEY)")
        }
    }

    fun getWordlistInfo(): WordlistInfo? {
        val db = readableDatabase
        val description = getInfo(db, INFO_DESCRIPTION) ?: return null
        return WordlistInfo(description, getInfo(db, INFO_WORD_COUNT)?.toIntOrNull() ?: 0)
    }

    fun setWordlistInfo(db: SQLiteDatabase, info: WordlistInfo) {
        setInfo(db, INFO_DESCRIPTION, info.description)
        setInfo(db, INFO_WORD_COUNT, info.wordCount.toString())
    }

    /** Removes everything that came from the word list, but keeps what was learned from typing. */
    fun removeWordlistData(db: SQLiteDatabase) {
        db.execSQL("DELETE FROM words WHERE user_count = 0")
        db.execSQL("UPDATE words SET freq = 0, from_dictionary = 0")
        db.execSQL("DELETE FROM bigrams WHERE user_count = 0")
        db.execSQL("UPDATE bigrams SET freq = 0, from_dictionary = 0")
        db.execSQL("DELETE FROM info")
    }

    fun clearLearnedWords() {
        writableDatabase.inTransaction { db ->
            db.execSQL("DELETE FROM words WHERE from_dictionary = 0")
            db.execSQL("UPDATE words SET user_count = 0")
            db.execSQL("DELETE FROM bigrams WHERE from_dictionary = 0")
            db.execSQL("UPDATE bigrams SET user_count = 0")
            db.execSQL("DELETE FROM addresses")
        }
    }

    /** Lets the words and email addresses the user removed from the suggestions be suggested again. */
    fun restoreRemovedWords() {
        writableDatabase.execSQL("DELETE FROM removed_words")
    }

    private fun getInfo(db: SQLiteDatabase, key: String): String? {
        db.rawQuery("SELECT value FROM info WHERE key = ?", arrayOf(key)).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    private fun setInfo(db: SQLiteDatabase, key: String, value: String) {
        val values = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        db.insertWithOnConflict("info", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }
}

internal inline fun SQLiteDatabase.inTransaction(block: (SQLiteDatabase) -> Unit) {
    beginTransaction()
    try {
        block(this)
        setTransactionSuccessful()
    } finally {
        endTransaction()
    }
}
