package org.fossify.keyboard.dialogs

import android.app.Activity
import android.content.res.ColorStateList
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.extensions.beInvisible
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.keyboard.R
import org.fossify.keyboard.databinding.DialogWordlistImportBinding

/**
 * Shows the progress of loading a word list, which can take a minute for large lists.
 * It cannot be dismissed by the user, [dismiss] is called when the import has finished.
 */
class WordlistImportDialog(activity: Activity) {
    private val binding = DialogWordlistImportBinding.inflate(activity.layoutInflater)
    private var dialog: AlertDialog? = null

    init {
        binding.wordlistImportProgress.progressTintList = ColorStateList.valueOf(activity.getProperPrimaryColor())
        setProgress(0)

        activity.getAlertDialogBuilder()
            .setCancelable(false)
            .apply {
                activity.setupDialogStuff(
                    view = binding.root,
                    dialog = this,
                    titleId = R.string.word_suggestions_importing,
                    cancelOnTouchOutside = false
                ) { alertDialog ->
                    dialog = alertDialog
                }
            }
    }

    /** @param percent 0..100, or a negative value when the progress is unknown */
    fun setProgress(percent: Int) {
        binding.apply {
            if (percent < 0) {
                wordlistImportProgress.isIndeterminate = true
                wordlistImportPercent.beInvisible()
            } else {
                wordlistImportProgress.isIndeterminate = false
                wordlistImportProgress.progress = percent
                wordlistImportPercent.text = root.context.getString(R.string.word_suggestions_import_percent, percent)
                wordlistImportPercent.beVisible()
            }
        }
    }

    fun dismiss() {
        dialog?.dismiss()
    }
}
