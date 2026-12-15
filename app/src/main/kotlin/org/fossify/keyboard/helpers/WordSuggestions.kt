package org.fossify.keyboard.helpers

import android.content.Context
import android.database.SQLException
import android.os.Handler
import android.os.Looper
import java.io.InputStream
import java.util.concurrent.ExecutorService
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
    private val learnedWords = LearnedWords(database)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val latestRequest = AtomicInteger()

    /**
     * Looks up suggestions off the main thread. Only the result of the latest request is delivered,
     * so fast typing never shows stale suggestions.
     */
    fun getSuggestions(previousWord: String?, prefix: String, callback: (List<String>) -> Unit) {
        executor.lookUpLatest(latestRequest, mainHandler, callback) {
            finder.find(previousWord, prefix, MAX_SUGGESTIONS)
        }
    }

    /** Like [getSuggestions], but for email addresses learned from typing. */
    fun getAddressSuggestions(prefix: String, callback: (List<String>) -> Unit) {
        executor.lookUpLatest(latestRequest, mainHandler, callback) {
            finder.findAddresses(prefix, MAX_SUGGESTIONS)
        }
    }

    fun cancelPendingSuggestions() {
        latestRequest.incrementAndGet()
    }

    /** Remembers that [word] was typed after [previousWord]. */
    fun learn(previousWord: String?, word: String) {
        if (isLearnableWord(word)) {
            val previous = previousWord?.takeIf { isLearnableWord(it) }
            executor.runInBackground { learnedWords.addWord(previous, word) }
        }
    }

    fun learnAddress(address: String) {
        if (isEmailAddress(address)) {
            executor.runInBackground { learnedWords.addEmailAddress(address) }
        }
    }

    /**
     * Stops suggesting [word]. Suggestions looked up after this call already leave it out, as
     * everything runs in order on the same thread.
     */
    fun removeSuggestion(word: String) {
        executor.runInBackground { learnedWords.removeWord(word) }
    }

    /** @see WordlistImporter.import */
    fun importWordlist(openStream: () -> InputStream, totalBytes: Long, onProgress: (Int) -> Unit): Int {
        return WordlistImporter(database).import(openStream, totalBytes, onProgress)
    }

    fun getWordlistInfo(): WordSuggestionsDatabase.WordlistInfo? = database.getWordlistInfo()

    fun clearLearnedWords() = database.clearLearnedWords()

    fun restoreRemovedSuggestions() = database.restoreRemovedWords()
}

private fun isLearnableWord(word: String): Boolean {
    return isValidWord(word) && word.any { it.isLetter() } && word.all { isWordCharacter(it) }
}

/** Runs [find] in the background and delivers its result on [handler], unless a newer request was made since. */
private fun ExecutorService.lookUpLatest(
    latestRequest: AtomicInteger,
    handler: Handler,
    callback: (List<String>) -> Unit,
    find: () -> List<String>
) {
    val requestId = latestRequest.incrementAndGet()
    execute {
        val words = try {
            find()
        } catch (ignored: SQLException) {
            emptyList()
        }

        handler.post {
            if (requestId == latestRequest.get()) {
                callback(words)
            }
        }
    }
}

/** Writing is best effort, a failed write must never disturb typing. */
private fun ExecutorService.runInBackground(action: () -> Unit) {
    execute {
        try {
            action()
        } catch (ignored: SQLException) {
        }
    }
}
