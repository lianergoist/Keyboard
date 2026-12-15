package org.fossify.keyboard.helpers

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

private const val MAX_FREQUENCY = 255
private const val GZIP_MAGIC_FIRST_BYTE = 0x1f
private const val GZIP_MAGIC_SECOND_BYTE = 0x8b

class InvalidWordlistException : Exception()

/**
 * Loads AOSP word lists in the text `.combined` format (optionally gzipped), as published at
 * https://codeberg.org/Helium314/aosp-dictionaries/src/branch/main/wordlists
 */
class WordlistImporter(private val database: WordSuggestionsDatabase) {
    companion object {
        /** Only this many of the most frequent words are kept, so that huge lists stay small and fast. */
        private const val MAX_IMPORTED_WORDS = 300_000
    }

    /**
     * Replaces the current word list with the given one, keeping learned words. Runs on the calling thread.
     * The stream is read twice: once to find the frequency cut-off, once to import.
     * @param totalBytes the size of the file, or a value <= 0 if unknown
     * @param onProgress called with 0..100 while importing, or -1 throughout if the size is unknown
     * @return the number of imported words
     */
    fun import(openStream: () -> InputStream, totalBytes: Long, onProgress: (Int) -> Unit): Int {
        val progress = ImportProgress(totalBytes, onProgress)
        val minFrequency = findMinFrequency(openStream, progress)
        progress.startImportPass()

        openWordlist(openStream, progress).use { reader ->
            val header = parseFields(readHeader(reader))
            var wordCount = 0
            database.writableDatabase.inTransaction { db ->
                database.removeWordlistData(db)
                val inserter = WordlistInserter(db)
                reader.forEachLine { line ->
                    progress.update()
                    if (inserter.insertLine(line.trim(), minFrequency)) {
                        wordCount++
                    }
                }

                val description = header["description"] ?: header["locale"].orEmpty()
                database.setWordlistInfo(db, WordSuggestionsDatabase.WordlistInfo(description, wordCount))
            }
            return wordCount
        }
    }

    private fun findMinFrequency(openStream: () -> InputStream, progress: ImportProgress): Int {
        val countsByFrequency = IntArray(MAX_FREQUENCY + 1)
        openWordlist(openStream, progress).use { reader ->
            readHeader(reader)
            reader.forEachLine { line ->
                progress.update()
                parseWordLine(line.trim())?.let { (_, freq) -> countsByFrequency[freq]++ }
            }
        }

        var kept = 0
        for (freq in MAX_FREQUENCY downTo 1) {
            kept += countsByFrequency[freq]
            if (kept > MAX_IMPORTED_WORDS) {
                return freq + 1
            }
        }
        return 1
    }

    private fun openWordlist(openStream: () -> InputStream, progress: ImportProgress): BufferedReader {
        val stream = BufferedInputStream(progress.track(openStream()))
        return if (isGzip(stream)) GZIPInputStream(stream).bufferedReader() else stream.bufferedReader()
    }

    private fun readHeader(reader: BufferedReader): String {
        var line = reader.readLine()
        while (line != null && line.isBlank()) {
            line = reader.readLine()
        }

        if (line == null || !line.trimStart().startsWith("dictionary=")) {
            throw InvalidWordlistException()
        }
        return line.trim()
    }

    private fun isGzip(stream: BufferedInputStream): Boolean {
        stream.mark(2)
        val first = stream.read()
        val second = stream.read()
        stream.reset()
        return first == GZIP_MAGIC_FIRST_BYTE && second == GZIP_MAGIC_SECOND_BYTE
    }
}

/**
 * Reports import progress based on the bytes read from the file. The first pass only counts
 * frequencies and is much faster than the second one, which writes to the database.
 */
private class ImportProgress(private val totalBytes: Long, private val onProgress: (Int) -> Unit) {
    companion object {
        private const val FIRST_PASS_SHARE = 15
        private const val MAX_PERCENT = 100
    }

    private var bytesRead = 0L
    private var isImportPass = false
    private var lastReported = Int.MIN_VALUE

    fun track(stream: InputStream): InputStream = object : FilterInputStream(stream) {
        override fun read(): Int = super.read().also { if (it >= 0) bytesRead++ }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return super.read(buffer, offset, length).also { if (it > 0) bytesRead += it }
        }

        override fun skip(count: Long): Long = super.skip(count).also { bytesRead += it }
    }

    fun startImportPass() {
        isImportPass = true
        bytesRead = 0
        update()
    }

    fun update() {
        val percent = if (totalBytes <= 0) {
            -1
        } else {
            val passFraction = (bytesRead.toDouble() / totalBytes).coerceIn(0.0, 1.0)
            val passStart = if (isImportPass) FIRST_PASS_SHARE else 0
            val passShare = if (isImportPass) MAX_PERCENT - FIRST_PASS_SHARE else FIRST_PASS_SHARE
            passStart + (passFraction * passShare).toInt()
        }

        if (percent != lastReported) {
            lastReported = percent
            onProgress(percent)
        }
    }
}

/** Writes word list lines to the database. Bigram lines belong to the word line above them. */
private class WordlistInserter(db: SQLiteDatabase) {
    private val insertWord = db.compileStatement(
        "INSERT OR IGNORE INTO words (word, word_lower, freq, from_dictionary) VALUES (?, ?, ?, 1)"
    )
    private val updateWord = db.compileStatement(
        "UPDATE words SET freq = MAX(freq, ?), from_dictionary = 1 WHERE word = ?"
    )
    private val insertBigram = db.compileStatement(
        "INSERT OR IGNORE INTO bigrams (prev, next, next_lower, freq, from_dictionary) VALUES (?, ?, ?, ?, 1)"
    )
    private val updateBigram = db.compileStatement(
        "UPDATE bigrams SET freq = MAX(freq, ?), from_dictionary = 1 WHERE prev = ? AND next = ?"
    )

    private var currentWord: String? = null

    /** @return true if a word was inserted */
    fun insertLine(line: String, minFrequency: Int): Boolean {
        if (line.startsWith("word=")) {
            currentWord = parseWordLine(line)?.takeIf { it.second >= minFrequency }?.let { (word, freq) ->
                insertOrUpdate(insertWord, updateWord, listOf(word, word.normalizeWord(), freq.toLong()), freq, word)
                word
            }
            return currentWord != null
        }

        val prev = currentWord
        if (line.startsWith("bigram=") && prev != null) {
            val fields = parseFields(line)
            val next = fields["bigram"]?.takeIf { isValidWord(it) } ?: return false
            val freq = parseFrequency(fields["f"]) ?: 0
            val prevNormalized = prev.normalizeWord()
            insertOrUpdate(
                insertBigram, updateBigram,
                listOf(prevNormalized, next, next.normalizeWord(), freq.toLong()), freq, prevNormalized, next
            )
        }
        return false
    }

    private fun insertOrUpdate(
        insert: SQLiteStatement,
        update: SQLiteStatement,
        insertValues: List<Any>,
        freq: Int,
        vararg keys: String
    ) {
        insert.bindAll(insertValues)
        if (insert.executeInsert() == -1L) {
            update.bindAll(listOf(freq.toLong()) + keys)
            update.executeUpdateDelete()
        }
    }

    private fun SQLiteStatement.bindAll(values: List<Any>) {
        clearBindings()
        values.forEachIndexed { index, value ->
            when (value) {
                is Long -> bindLong(index + 1, value)
                else -> bindString(index + 1, value.toString())
            }
        }
    }
}

/** @return the word and its frequency, or null if it should never be suggested */
private fun parseWordLine(line: String): Pair<String, Int>? {
    if (!line.startsWith("word=")) {
        return null
    }

    val fields = parseFields(line)
    val word = fields["word"]?.takeIf { isValidWord(it) } ?: return null
    val freq = parseFrequency(fields["f"]) ?: return null
    val isHidden = fields["not_a_word"] == "true" || fields["possibly_offensive"] == "true" || freq == 0
    return if (isHidden) null else word to freq
}

private fun parseFields(line: String): Map<String, String> {
    return line.split(',').mapNotNull { field ->
        val separator = field.indexOf('=')
        if (separator <= 0) null else field.substring(0, separator) to field.substring(separator + 1)
    }.toMap()
}

private fun parseFrequency(value: String?): Int? {
    return if (value == "whitelist") MAX_FREQUENCY else value?.toIntOrNull()?.coerceIn(0, MAX_FREQUENCY)
}
