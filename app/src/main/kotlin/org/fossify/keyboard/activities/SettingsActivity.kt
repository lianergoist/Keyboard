package org.fossify.keyboard.activities

import android.content.Intent
import android.database.SQLException
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.launchViewIntent
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isTiramisuPlus
import org.fossify.commons.models.RadioItem
import org.fossify.keyboard.R
import org.fossify.keyboard.databinding.ActivitySettingsBinding
import org.fossify.keyboard.dialogs.ManageKeyboardLanguagesDialog
import org.fossify.keyboard.dialogs.WordlistImportDialog
import org.fossify.keyboard.extensions.config
import org.fossify.keyboard.extensions.getCurrentVoiceInputMethod
import org.fossify.keyboard.extensions.getKeyboardLanguageText
import org.fossify.keyboard.extensions.getKeyboardLanguagesRadioItems
import org.fossify.keyboard.extensions.getVoiceInputMethods
import org.fossify.keyboard.extensions.getVoiceInputRadioItems
import org.fossify.keyboard.helpers.KEYBOARD_HEIGHT_100_PERCENT
import org.fossify.keyboard.helpers.KEYBOARD_HEIGHT_120_PERCENT
import org.fossify.keyboard.helpers.KEYBOARD_HEIGHT_140_PERCENT
import org.fossify.keyboard.helpers.KEYBOARD_HEIGHT_160_PERCENT
import org.fossify.keyboard.helpers.KEYBOARD_HEIGHT_70_PERCENT
import org.fossify.keyboard.helpers.KEYBOARD_HEIGHT_80_PERCENT
import org.fossify.keyboard.helpers.KEYBOARD_HEIGHT_90_PERCENT
import org.fossify.keyboard.helpers.SOUND_ALWAYS
import org.fossify.keyboard.helpers.SOUND_NONE
import org.fossify.keyboard.helpers.InvalidWordlistException
import org.fossify.keyboard.helpers.SOUND_SYSTEM
import org.fossify.keyboard.helpers.WordSuggestions
import java.io.IOException
import java.util.Locale
import kotlin.system.exitProcess

class SettingsActivity : SimpleActivity() {
    private val binding by viewBinding(ActivitySettingsBinding::inflate)

    private val pickWordlist = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importWordlist(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(settingsNestedScrollview))
            setupMaterialScrollListener(binding.settingsNestedScrollview, binding.settingsAppbar)
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.settingsAppbar, NavigationIcon.Arrow)

        setupCustomizeColors()
        setupUseEnglish()
        setupLanguage()
        setupManageClipboardItems()
        setupVibrateOnKeypress()
        setupSoundOnKeypress()
        setupShowPopupOnKeypress()
        setupShowKeyBorders()
        setupManageKeyboardLanguages()
        setupKeyboardLanguage()
        setupKeyboardHeightMultiplier()
        setupShowEmojiKey()
        setupShowLanguageSwitchKey()
        setupShowClipboardContent()
        setupSentencesCapitalization()
        setupWordSuggestions()
        setupShowNumbersRow()
        setupVoiceInputMethod()

        binding.apply {
            updateTextColors(settingsNestedScrollview)

            arrayOf(
                settingsColorCustomizationSectionLabel,
                settingsGeneralSettingsLabel,
                settingsLayoutAppearanceLabel,
                settingsKeypressLabel,
                settingsTypingInputLabel,
                settingsClipboardSettingsLabel
            ).forEach {
                it.setTextColor(getProperPrimaryColor())
            }
        }
    }

    private fun setupCustomizeColors() {
        binding.apply {
            settingsColorCustomizationHolder.setOnClickListener {
                startCustomizationActivity()
            }
        }
    }

    private fun setupUseEnglish() {
        binding.apply {
            settingsUseEnglishHolder.beVisibleIf((config.wasUseEnglishToggled || Locale.getDefault().language != "en") && !isTiramisuPlus())
            settingsUseEnglish.isChecked = config.useEnglish
            settingsUseEnglishHolder.setOnClickListener {
                settingsUseEnglish.toggle()
                config.useEnglish = settingsUseEnglish.isChecked
                exitProcess(0)
            }
        }
    }

    private fun setupLanguage() {
        binding.apply {
            settingsLanguage.text = Locale.getDefault().displayLanguage
            settingsLanguageHolder.beVisibleIf(isTiramisuPlus())
            settingsLanguageHolder.setOnClickListener {
                launchChangeAppLanguageIntent()
            }
        }
    }

    private fun setupManageClipboardItems() {
        binding.settingsManageClipboardItemsHolder.setOnClickListener {
            Intent(this, ManageClipboardItemsActivity::class.java).apply {
                startActivity(this)
            }
        }
    }

    private fun setupVibrateOnKeypress() {
        binding.apply {
            settingsVibrateOnKeypress.isChecked = config.vibrateOnKeypress
            settingsVibrateOnKeypressHolder.setOnClickListener {
                settingsVibrateOnKeypress.toggle()
                config.vibrateOnKeypress = settingsVibrateOnKeypress.isChecked
            }
        }
    }

    private fun setupSoundOnKeypress() {
        binding.apply {
            settingsSoundOnKeypress.text = getSoundOnKeypressText(config.soundOnKeypress)
            settingsSoundOnKeypressHolder.setOnClickListener {
                val items = arrayListOf(
                    RadioItem(SOUND_NONE, getString(R.string.sound_none)),
                    RadioItem(SOUND_SYSTEM, getString(R.string.sound_system)),
                    RadioItem(SOUND_ALWAYS, getString(R.string.sound_always))
                )
                RadioGroupDialog(
                    activity = this@SettingsActivity,
                    items = items,
                    checkedItemId = config.soundOnKeypress
                ) {
                    config.soundOnKeypress = it as Int
                    settingsSoundOnKeypress.text = getSoundOnKeypressText(config.soundOnKeypress)
                }
            }
        }
    }

    private fun getSoundOnKeypressText(mode: Int): String = getString(
        when (mode) {
            SOUND_SYSTEM -> R.string.sound_system
            SOUND_ALWAYS -> R.string.sound_always
            else -> R.string.sound_none
        }
    )

    private fun setupShowPopupOnKeypress() {
        binding.apply {
            settingsShowPopupOnKeypress.isChecked = config.showPopupOnKeypress
            settingsShowPopupOnKeypressHolder.setOnClickListener {
                settingsShowPopupOnKeypress.toggle()
                config.showPopupOnKeypress = settingsShowPopupOnKeypress.isChecked
            }
        }
    }

    private fun setupShowKeyBorders() {
        binding.apply {
            settingsShowKeyBorders.isChecked = config.showKeyBorders
            settingsShowKeyBordersHolder.setOnClickListener {
                settingsShowKeyBorders.toggle()
                config.showKeyBorders = settingsShowKeyBorders.isChecked
            }
        }
    }

    private fun setupManageKeyboardLanguages() {
        binding.apply {
            settingsManageKeyboardLanguagesHolder.setOnClickListener {
                ManageKeyboardLanguagesDialog(this@SettingsActivity) {
                    settingsKeyboardLanguage.text = getKeyboardLanguageText(config.keyboardLanguage)
                }
            }
        }
    }

    private fun setupKeyboardLanguage() {
        binding.apply {
            settingsKeyboardLanguage.text = getKeyboardLanguageText(config.keyboardLanguage)
            settingsKeyboardLanguageHolder.setOnClickListener {
                val items = getKeyboardLanguagesRadioItems()
                RadioGroupDialog(this@SettingsActivity, items, config.keyboardLanguage) {
                    config.keyboardLanguage = it as Int
                    settingsKeyboardLanguage.text = getKeyboardLanguageText(config.keyboardLanguage)
                }
            }
        }
    }

    private fun setupKeyboardHeightMultiplier() {
        binding.apply {
            settingsKeyboardHeightMultiplier.text =
                getKeyboardHeightPercentageText(config.keyboardHeightPercentage)
            settingsKeyboardHeightMultiplierHolder.setOnClickListener {
                val items = arrayListOf(
                    RadioItem(
                        id = KEYBOARD_HEIGHT_70_PERCENT,
                        title = getKeyboardHeightPercentageText(KEYBOARD_HEIGHT_70_PERCENT)
                    ),
                    RadioItem(
                        id = KEYBOARD_HEIGHT_80_PERCENT,
                        title = getKeyboardHeightPercentageText(KEYBOARD_HEIGHT_80_PERCENT)
                    ),
                    RadioItem(
                        id = KEYBOARD_HEIGHT_90_PERCENT,
                        title = getKeyboardHeightPercentageText(KEYBOARD_HEIGHT_90_PERCENT)
                    ),
                    RadioItem(
                        id = KEYBOARD_HEIGHT_100_PERCENT,
                        title = getKeyboardHeightPercentageText(KEYBOARD_HEIGHT_100_PERCENT)
                    ),
                    RadioItem(
                        id = KEYBOARD_HEIGHT_120_PERCENT,
                        title = getKeyboardHeightPercentageText(KEYBOARD_HEIGHT_120_PERCENT)
                    ),
                    RadioItem(
                        id = KEYBOARD_HEIGHT_140_PERCENT,
                        title = getKeyboardHeightPercentageText(KEYBOARD_HEIGHT_140_PERCENT)
                    ),
                    RadioItem(
                        id = KEYBOARD_HEIGHT_160_PERCENT,
                        title = getKeyboardHeightPercentageText(KEYBOARD_HEIGHT_160_PERCENT)
                    ),
                )

                RadioGroupDialog(this@SettingsActivity, items, config.keyboardHeightPercentage) {
                    config.keyboardHeightPercentage = it as Int
                    settingsKeyboardHeightMultiplier.text =
                        getKeyboardHeightPercentageText(config.keyboardHeightPercentage)
                }
            }
        }
    }

    private fun getKeyboardHeightPercentageText(keyboardHeightPercentage: Int): String =
        "$keyboardHeightPercentage%"

    private fun setupShowClipboardContent() {
        binding.apply {
            settingsShowClipboardContent.isChecked = config.showClipboardContent
            settingsShowClipboardContentHolder.setOnClickListener {
                settingsShowClipboardContent.toggle()
                config.showClipboardContent = settingsShowClipboardContent.isChecked
            }
        }
    }

    private fun setupSentencesCapitalization() {
        binding.apply {
            settingsStartSentencesCapitalized.isChecked = config.enableSentencesCapitalization
            settingsStartSentencesCapitalizedHolder.setOnClickListener {
                settingsStartSentencesCapitalized.toggle()
                config.enableSentencesCapitalization = settingsStartSentencesCapitalized.isChecked
            }
        }
    }

    private fun setupWordSuggestions() {
        binding.apply {
            settingsShowWordSuggestions.isChecked = config.showWordSuggestions
            settingsShowWordSuggestionsHolder.setOnClickListener {
                settingsShowWordSuggestions.toggle()
                config.showWordSuggestions = settingsShowWordSuggestions.isChecked
                updateWordSuggestionsVisibility()
            }

            settingsWordlistHolder.setOnClickListener {
                pickWordlist.launch(arrayOf("*/*"))
            }

            settingsDownloadWordlistsHolder.setOnClickListener {
                launchViewIntent(WordSuggestions.WORDLISTS_URL)
            }

            settingsLearnFromTyping.isChecked = config.learnFromTyping
            settingsLearnFromTypingHolder.setOnClickListener {
                settingsLearnFromTyping.toggle()
                config.learnFromTyping = settingsLearnFromTyping.isChecked
            }

            settingsClearLearnedWordsHolder.setOnClickListener {
                ConfirmationDialog(
                    activity = this@SettingsActivity,
                    messageId = R.string.word_suggestions_clear_learned_confirmation
                ) {
                    ensureBackgroundThread {
                        WordSuggestions.getInstance(this@SettingsActivity).clearLearnedWords()
                        toast(R.string.word_suggestions_learned_cleared)
                    }
                }
            }

            settingsRestoreRemovedSuggestionsHolder.setOnClickListener {
                ConfirmationDialog(
                    activity = this@SettingsActivity,
                    messageId = R.string.word_suggestions_restore_removed_confirmation
                ) {
                    ensureBackgroundThread {
                        WordSuggestions.getInstance(this@SettingsActivity).restoreRemovedSuggestions()
                        toast(R.string.word_suggestions_removed_restored)
                    }
                }
            }
        }

        updateWordSuggestionsVisibility()
        updateWordlistInfo()
    }

    private fun updateWordSuggestionsVisibility() {
        val isEnabled = config.showWordSuggestions
        binding.apply {
            arrayOf(
                settingsWordlistHolder,
                settingsDownloadWordlistsHolder,
                settingsLearnFromTypingHolder,
                settingsClearLearnedWordsHolder,
                settingsRestoreRemovedSuggestionsHolder
            ).forEach {
                it.beVisibleIf(isEnabled)
            }
        }
    }

    private fun updateWordlistInfo() {
        ensureBackgroundThread {
            val info = WordSuggestions.getInstance(this).getWordlistInfo()
            runOnUiThread {
                binding.settingsWordlistValue.text = if (info == null) {
                    getString(R.string.word_suggestions_no_wordlist)
                } else {
                    getString(R.string.word_suggestions_wordlist_summary, info.description, info.wordCount)
                }
            }
        }
    }

    private fun importWordlist(uri: Uri) {
        val progressDialog = WordlistImportDialog(this)
        ensureBackgroundThread {
            try {
                val wordCount = WordSuggestions.getInstance(this).importWordlist(
                    openStream = {
                        contentResolver.openInputStream(uri) ?: throw InvalidWordlistException()
                    },
                    totalBytes = getFileSize(uri),
                    onProgress = { percent -> runOnUiThread { progressDialog.setProgress(percent) } }
                )

                toast(getString(R.string.word_suggestions_imported, wordCount))
                updateWordlistInfo()
            } catch (ignored: InvalidWordlistException) {
                toast(R.string.word_suggestions_invalid_wordlist)
            } catch (e: IOException) {
                showErrorToast(e)
            } catch (e: SQLException) {
                showErrorToast(e)
            } catch (e: SecurityException) {
                showErrorToast(e)
            } finally {
                runOnUiThread { progressDialog.dismiss() }
            }
        }
    }

    /** @return the size of the file in bytes, or -1 if the provider doesn't know it */
    private fun getFileSize(uri: Uri): Long {
        return contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
        } ?: -1L
    }

    private fun setupShowEmojiKey() {
        binding.apply {
            settingsShowEmojiKeyHolder.setOnClickListener {
                settingsShowEmojiKey.toggle()
                config.showEmojiKey = settingsShowEmojiKey.isChecked
                if (settingsShowEmojiKey.isChecked) {
                    config.showLanguageSwitchKey = false
                    settingsShowLanguageSwitchKey.isChecked = false
                }
            }
            settingsShowEmojiKey.isChecked = config.showEmojiKey
        }
    }

    private fun setupShowLanguageSwitchKey() {
        binding.apply {
            settingsShowLanguageSwitchKeyHolder.setOnClickListener {
                settingsShowLanguageSwitchKey.toggle()
                config.showLanguageSwitchKey = settingsShowLanguageSwitchKey.isChecked
                if (settingsShowLanguageSwitchKey.isChecked) {
                    config.showEmojiKey = false
                    settingsShowEmojiKey.isChecked = false
                }
            }
            settingsShowLanguageSwitchKey.isChecked = config.showLanguageSwitchKey
        }
    }

    private fun setupShowNumbersRow() {
        binding.apply {
            settingsShowNumbersRow.isChecked = config.showNumbersRow
            settingsShowNumbersRowHolder.setOnClickListener {
                settingsShowNumbersRow.toggle()
                config.showNumbersRow = settingsShowNumbersRow.isChecked
            }
        }
    }

    private fun setupVoiceInputMethod() {
        binding.apply {
            settingsVoiceInputMethodValue.text =
                getCurrentVoiceInputMethod()?.first?.loadLabel(packageManager)
                    ?: getString(R.string.none)
            settingsVoiceInputMethodHolder.setOnClickListener {
                val inputMethods = getVoiceInputMethods()
                if (inputMethods.isEmpty()) {
                    toast(R.string.no_app_found)
                    return@setOnClickListener
                }

                RadioGroupDialog(
                    activity = this@SettingsActivity,
                    items = getVoiceInputRadioItems(),
                    checkedItemId = inputMethods.indexOf(getCurrentVoiceInputMethod(inputMethods))
                ) {
                    config.voiceInputMethod = inputMethods.getOrNull(it as Int)?.first?.id.orEmpty()
                    settingsVoiceInputMethodValue.text =
                        getCurrentVoiceInputMethod(inputMethods)?.first?.loadLabel(packageManager)
                            ?: getString(R.string.none)
                }
            }
        }
    }
}
