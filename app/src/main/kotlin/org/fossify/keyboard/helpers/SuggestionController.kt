package org.fossify.keyboard.helpers

import android.content.Context
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_MASK_CLASS
import android.text.InputType.TYPE_MASK_VARIATION
import android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
import android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_URI
import android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
import android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
import android.view.inputmethod.InputConnection
import org.fossify.keyboard.extensions.config
import org.fossify.keyboard.extensions.isDeviceLocked

/**
 * Connects the keyboard to [WordSuggestions]: decides when suggestions are shown, inserts picked
 * suggestions and learns from what is typed.
 */
class SuggestionController(
    private val context: Context,
    private val showSuggestions: (List<String>) -> Unit
) {
    companion object {
        // how much text around the cursor is read to find the current and previous word
        private const val CONTEXT_LENGTH = 64

        private val NO_SUGGESTIONS_VARIATIONS = setOf(
            TYPE_TEXT_VARIATION_PASSWORD,
            TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            TYPE_TEXT_VARIATION_WEB_PASSWORD,
            TYPE_TEXT_VARIATION_URI
        )

        private val EMAIL_VARIATIONS = setOf(
            TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        )

        // typing one of these right after a picked suggestion removes the space that was added after it
        private val SPACE_REMOVING_PUNCTUATION = setOf('.', ',', '!', '?', ':', ';', ')')
    }

    private enum class Mode { NONE, WORDS, EMAIL_ADDRESSES }

    private val suggestions = WordSuggestions.getInstance(context)
    private var mode = Mode.NONE
    private var learningEnabled = false

    // the content of an email field, learned when the user leaves the field
    private var pendingEmailAddress: String? = null

    // the text a picked suggestion inserted, ending with a space, until the next key press
    private var autoSpacedSuggestion: String? = null

    fun onStartInput(editorInfo: EditorInfo) {
        onFinishInput()

        val inputClass = editorInfo.inputType and TYPE_MASK_CLASS
        val variation = editorInfo.inputType and TYPE_MASK_VARIATION
        val config = context.config
        val canSuggest = config.showWordSuggestions &&
            inputClass == TYPE_CLASS_TEXT &&
            variation !in NO_SUGGESTIONS_VARIATIONS &&
            config.keyboardLanguage != LANGUAGE_VIETNAMESE_TELEX &&
            !context.isDeviceLocked

        mode = when {
            !canSuggest -> Mode.NONE
            variation in EMAIL_VARIATIONS -> Mode.EMAIL_ADDRESSES
            (editorInfo.inputType and TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0 -> Mode.NONE
            else -> Mode.WORDS
        }

        // incognito keyboards (e.g. private browser tabs) ask us not to learn anything
        learningEnabled = mode != Mode.NONE &&
            config.learnFromTyping &&
            (editorInfo.imeOptions and IME_FLAG_NO_PERSONALIZED_LEARNING) == 0

        if (mode == Mode.NONE) {
            hide()
        }
    }

    fun onFinishInput() {
        autoSpacedSuggestion = null
        val address = pendingEmailAddress ?: return
        pendingEmailAddress = null
        if (learningEnabled) {
            suggestions.learnAddress(address)
        }
    }

    fun hide() {
        suggestions.cancelPendingSuggestions()
        showSuggestions(emptyList())
    }

    /** Called whenever the text or the cursor changed. */
    fun update(inputConnection: InputConnection?, hasSelection: Boolean) {
        if (mode == Mode.NONE) {
            return
        }

        val textBeforeCursor = inputConnection?.getTextBeforeCursor(CONTEXT_LENGTH, 0)
        val textAfterCursor = inputConnection?.getTextAfterCursor(CONTEXT_LENGTH, 0)
        if (textBeforeCursor == null || textAfterCursor == null) {
            hide()
            return
        }

        val token = getTokenBeforeCursor(textBeforeCursor)
        if (mode == Mode.EMAIL_ADDRESSES) {
            val fieldAddress = token + textAfterCursor.takeWhile { !it.isWhitespace() }
            pendingEmailAddress = fieldAddress.takeIf { isEmailAddress(it) }
        }

        // don't suggest anything when the cursor is in the middle of a word or address
        val isAddressInput = mode == Mode.EMAIL_ADDRESSES || '@' in token
        val nextChar = textAfterCursor.firstOrNull()
        val isInsideToken = nextChar != null &&
            if (isAddressInput) !nextChar.isWhitespace() else isWordCharacter(nextChar)

        when {
            hasSelection || isInsideToken -> hide()
            isAddressInput -> suggestEmailAddresses(token)
            else -> suggestWords(textBeforeCursor)
        }
    }

    /**
     * Called before a key is handled, with a positive character code or one of the negative
     * [MyKeyboard] key codes. Learns finished words and removes the space after a picked suggestion
     * when it is followed by punctuation.
     */
    fun onKey(inputConnection: InputConnection, code: Int) {
        val autoSpacedText = autoSpacedSuggestion
        autoSpacedSuggestion = null

        if (code == MyKeyboard.KEYCODE_ENTER) {
            learnCurrentWord(inputConnection, typedChar = null)
        } else if (code > 0 && !isWordCharacter(code.toChar())) {
            val typedChar = code.toChar()
            val removedSpace = typedChar in SPACE_REMOVING_PUNCTUATION &&
                removeAutoInsertedSpace(inputConnection, autoSpacedText)

            // a picked suggestion has been learned already
            if (!removedSpace) {
                learnCurrentWord(inputConnection, typedChar)
            }
        }
    }

    fun onSuggestionPicked(inputConnection: InputConnection, suggestion: String) {
        val textBeforeCursor = inputConnection.getTextBeforeCursor(CONTEXT_LENGTH, 0) ?: ""
        val wordContext = getWordContext(textBeforeCursor)
        val isAddress = '@' in suggestion
        val replacedLength = if (isAddress) {
            getTokenBeforeCursor(textBeforeCursor).length
        } else {
            wordContext.currentWord.length
        }

        // a space would make the content of an email field invalid
        val insertedText = if (mode == Mode.EMAIL_ADDRESSES) suggestion else "$suggestion "
        inputConnection.beginBatchEdit()
        if (replacedLength > 0) {
            inputConnection.deleteSurroundingText(replacedLength, 0)
        }
        inputConnection.commitText(insertedText, 1)
        inputConnection.endBatchEdit()
        autoSpacedSuggestion = insertedText.takeIf { it.endsWith(' ') }

        // in email fields, the address is learned when the field is left
        if (learningEnabled && mode == Mode.WORDS) {
            if (isAddress) {
                suggestions.learnAddress(suggestion)
            } else {
                suggestions.learn(wordContext.previousWord, suggestion)
            }
        }
    }

    private fun suggestWords(textBeforeCursor: CharSequence) {
        val wordContext = getWordContext(textBeforeCursor)
        if (wordContext.currentWord.isEmpty() && wordContext.previousWord == null) {
            hide()
            return
        }

        val typed = wordContext.currentWord
        suggestions.getSuggestions(wordContext.previousWord, typed) { words ->
            showSuggestions(words.map { matchCase(it, typed) }.distinct())
        }
    }

    private fun suggestEmailAddresses(typed: String) {
        if (typed.isEmpty()) {
            hide()
            return
        }

        suggestions.getAddressSuggestions(typed) { addresses ->
            showSuggestions(addresses.filterNot { it.equals(typed, ignoreCase = true) })
        }
    }

    /**
     * Learns the word before the cursor when it is finished by [typedChar], or by Enter if null.
     * Email addresses are learned as a whole, never as separate words.
     */
    private fun learnCurrentWord(inputConnection: InputConnection, typedChar: Char?) {
        if (!learningEnabled || mode != Mode.WORDS) {
            return
        }

        val textBeforeCursor = inputConnection.getTextBeforeCursor(CONTEXT_LENGTH, 0) ?: return
        val token = getTokenBeforeCursor(textBeforeCursor)
        if ('@' in token || typedChar == '@') {
            val isAddressFinished = typedChar == null || typedChar.isWhitespace()
            val address = token.trimEnd { it in SPACE_REMOVING_PUNCTUATION }
            if (isAddressFinished) {
                suggestions.learnAddress(address)
            }
            return
        }

        val wordContext = getWordContext(textBeforeCursor)
        if (wordContext.currentWord.isNotEmpty()) {
            suggestions.learn(wordContext.previousWord, wordContext.currentWord)
        }
    }

    /** @return true if the space after a just picked suggestion was removed */
    private fun removeAutoInsertedSpace(inputConnection: InputConnection, autoSpacedText: String?): Boolean {
        if (autoSpacedText == null) {
            return false
        }

        val textBeforeCursor = inputConnection.getTextBeforeCursor(autoSpacedText.length, 0)?.toString()
        return textBeforeCursor == autoSpacedText && inputConnection.deleteSurroundingText(1, 0)
    }
}
