package org.fossify.keyboard.helpers

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.core.content.res.ResourcesCompat
import org.fossify.keyboard.R
import org.fossify.keyboard.helpers.MyKeyboard.Companion.EDGE_LEFT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.EDGE_RIGHT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_ARROW_LEFT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_ARROW_RIGHT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_CAPS_LOCK
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_DELETE
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_ENTER
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_MODE_CHANGE
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_SHIFT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_SPACE
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_TAB
import org.fossify.keyboard.helpers.MyKeyboard.Key
import kotlin.math.roundToInt

/**
 * Rearranges letter layouts on tablets, where there is room for more keys, like the keyboards of most tablets:
 * - the row above the Shift row's neighbour starts with Tab and ends with Backspace
 * - the row above the Shift row starts with Caps Lock and ends with Enter
 * - the Shift row gets a Shift key at either end and the comma, period and hyphen keys before the second one
 * - the bottom row ends with left and right arrow keys and a second key for the symbols
 *
 * Layouts without a Shift key, like Arabic or Hebrew, only get the arrow keys.
 */
object TabletKeys {
    // the keys are rearranged on screens at least this wide
    private const val TABLET_MIN_SMALLEST_WIDTH_DP = 600

    // the keys at the ends of the letter rows are at least this many times as wide as a letter key
    private const val MIN_SIDE_KEY_WIDTH_FACTOR = 1.3f

    // the share of the room left in a letter row that goes to the key at its start, the rest goes to the key at its end
    private const val TAB_KEY_SHARE = 0.45f
    private const val CAPS_LOCK_KEY_SHARE = 0.5f
    private const val SHIFT_KEY_SHARE = 0.5f

    private const val WIDE_BOTTOM_KEY_WIDTH_PERCENT = 0.1f
    private const val ARROW_KEY_WIDTH_PERCENT = 0.08f
    private val ARROW_KEY_CODES = setOf(KEYCODE_ARROW_LEFT, KEYCODE_ARROW_RIGHT)
    private const val MIN_SPACE_KEY_WIDTH_PERCENT = 0.15f

    // the comma, period and hyphen keys are narrower than the letter keys, leaving more room for the Shift keys
    private const val PUNCTUATION_KEY_WIDTH_FACTOR = 0.8f

    private const val COMMA = ","
    private const val PERIOD = "."
    private const val HYPHEN = "-"
    private const val HYPHEN_POPUP_CHARACTERS = "_–—"

    fun isTablet(context: Context): Boolean {
        return context.resources.configuration.smallestScreenWidthDp >= TABLET_MIN_SMALLEST_WIDTH_DP
    }

    fun addTo(keyboard: MyKeyboard, context: Context) {
        val keys = keyboard.mKeys ?: return
        val rows = keys.groupBy { it.y }.toSortedMap().values.map { row -> row.sortedBy { it.x }.toMutableList() }
        val shiftRowIndex = rows.indexOfFirst { row -> row.any { it.code == KEYCODE_SHIFT } }
        val bottomRow = rows.last()
        if (shiftRowIndex >= 2 && shiftRowIndex < rows.lastIndex) {
            rearrangeLetterRows(keyboard, context, rows.subList(shiftRowIndex - 2, shiftRowIndex + 1), bottomRow)
        }

        addArrowKeys(keyboard, context, bottomRow)
        keyboard.mKeys = rows.flatten().toMutableList()
    }

    /** Rearranges the Tab, Caps Lock and Shift rows, in this order, with keys from the Shift row and the bottom row */
    private fun rearrangeLetterRows(
        keyboard: MyKeyboard,
        context: Context,
        letterRows: List<MutableList<Key>>,
        bottomRow: MutableList<Key>
    ) {
        val shiftRow = letterRows.last()
        val deleteKey = shiftRow.firstOrNull { it.code == KEYCODE_DELETE } ?: return
        val enterKey = bottomRow.firstOrNull { it.code == KEYCODE_ENTER } ?: return
        val shiftKey = shiftRow.first { it.code == KEYCODE_SHIFT }
        shiftRow.removeAll(listOf(deleteKey, shiftKey))

        // a second key for the symbols takes the place of Enter, as on most tablet keyboards
        val modeChangeKey = bottomRow.firstOrNull { it.code == KEYCODE_MODE_CHANGE }
        bottomRow.remove(enterKey)
        if (modeChangeKey != null) {
            bottomRow.add(createKey(keyboard, modeChangeKey, KEYCODE_MODE_CHANGE).apply { label = modeChangeKey.label })
        }

        // the comma and period keys move up with their popups, unless the shift row has them already
        val letterKey = shiftRow.first()
        val punctuationWidth = (letterKey.width * PUNCTUATION_KEY_WIDTH_FACTOR).roundToInt()
        listOf(COMMA, PERIOD).forEach { label ->
            if (shiftRow.none { it.label == label }) {
                bottomRow.firstOrNull { it.label == label }?.let {
                    bottomRow.remove(it)
                    it.width = punctuationWidth
                    shiftRow.add(it)
                }
            }
        }

        if (shiftRow.none { it.label == HYPHEN }) {
            shiftRow.add(createKey(keyboard, letterKey, HYPHEN[0].code).apply {
                label = HYPHEN
                width = punctuationWidth
                popupCharacters = HYPHEN_POPUP_CHARACTERS
                popupResId = R.xml.keyboard_popup_template
            })
        }

        val tabKey = createKey(keyboard, letterKey, KEYCODE_TAB, context, R.drawable.ic_keyboard_tab_vector)
        val capsLockIcon = R.drawable.ic_caps_underlined_vector
        val capsLockKey = createKey(keyboard, letterKey, KEYCODE_CAPS_LOCK, context, capsLockIcon)
        val secondShiftKey = createKey(keyboard, letterKey, KEYCODE_SHIFT, context, R.drawable.ic_caps_outline_vector)

        // the letters get the same size in all three rows, and the keys at the ends of the rows fill the room left
        val displayWidth = keyboard.mDisplayWidth
        val letterWidth = letterRows.flatten().map { it.width }.sorted().let { it[it.size / 2] }
        val minSideKeysWidth = 2 * MIN_SIDE_KEY_WIDTH_FACTOR * letterWidth
        val scale = letterRows.minOf { row -> displayWidth / (row.sumOf { it.width } + minSideKeysWidth) }
        val sideKeys = listOf(
            Triple(tabKey, deleteKey, TAB_KEY_SHARE),
            Triple(capsLockKey, enterKey, CAPS_LOCK_KEY_SHARE),
            Triple(shiftKey, secondShiftKey, SHIFT_KEY_SHARE)
        )

        letterRows.zip(sideKeys).forEach { (row, sideKeys) ->
            val (firstKey, lastKey, firstKeyShare) = sideKeys
            val y = row.first().y
            row.forEach { it.width = (it.width * scale).roundToInt() }
            val roomLeft = displayWidth - row.sumOf { it.width }
            firstKey.width = (roomLeft * firstKeyShare).roundToInt()
            lastKey.width = roomLeft - firstKey.width
            row.add(0, firstKey)
            row.add(lastKey)
            // the keys moved here from other rows take the row's place too
            row.forEach { it.y = y }
            layOutRow(row)
        }

        // Caps Lock gets a width halfway between Tab and Shift above and below it, so the left edge steps evenly,
        // Enter takes the rest of its row
        val capsLockRow = letterRows[1]
        val capsLockRowWidth = capsLockKey.width + enterKey.width
        capsLockKey.width = (tabKey.width + shiftKey.width) / 2
        enterKey.width = capsLockRowWidth - capsLockKey.width
        layOutRow(capsLockRow)
    }

    /**
     * Adds left and right arrow keys before the last key of the bottom row if that is Enter or a second ?123 key,
     * otherwise at the end of the row, narrowing the other keys to make room
     */
    private fun addArrowKeys(keyboard: MyKeyboard, context: Context, row: MutableList<Key>) {
        val spaceKey = row.firstOrNull { it.code == KEYCODE_SPACE } ?: return
        val displayWidth = keyboard.mDisplayWidth
        val arrowWidth = (displayWidth * ARROW_KEY_WIDTH_PERCENT).roundToInt()
        val wideKeyWidth = (displayWidth * WIDE_BOTTOM_KEY_WIDTH_PERCENT).roundToInt()
        val arrowKeys = listOf(
            createKey(keyboard, spaceKey, KEYCODE_ARROW_LEFT, context, R.drawable.ic_keyboard_arrow_left_vector),
            createKey(keyboard, spaceKey, KEYCODE_ARROW_RIGHT, context, R.drawable.ic_keyboard_arrow_right_vector)
        ).onEach {
            it.width = arrowWidth
            it.repeatable = true
        }

        // Enter keeps its width when it stays in the bottom row, the other keys apart from Space get narrower,
        // the second ?123 key as narrow as the arrow keys
        val endKey = row.last().takeIf {
            it.code == KEYCODE_ENTER || (it.code == KEYCODE_MODE_CHANGE && it !== row.first())
        }
        val narrowKeys = row.filter { it !== spaceKey && it.code != KEYCODE_ENTER } + arrowKeys
        val narrowWidths = narrowKeys.map {
            if (it.code in ARROW_KEY_CODES || it === endKey) arrowWidth else wideKeyWidth
        }
        val enterWidth = row.filter { it.code == KEYCODE_ENTER }.sumOf { it.width }
        val spaceWidth = displayWidth - enterWidth - narrowWidths.sum()
        if (spaceWidth < displayWidth * MIN_SPACE_KEY_WIDTH_PERCENT) {
            return
        }

        narrowKeys.zip(narrowWidths).forEach { (key, width) -> key.width = width }
        spaceKey.width = spaceWidth
        row.addAll(if (endKey == null) row.size else row.lastIndex, arrowKeys)
        layOutRow(row)
    }

    private fun createKey(
        keyboard: MyKeyboard,
        rowKey: Key,
        code: Int,
        context: Context? = null,
        @DrawableRes iconId: Int = 0
    ): Key {
        val row = MyKeyboard.Row(keyboard).apply { defaultHeight = rowKey.height }
        return Key(row).apply {
            this.code = code
            y = rowKey.y
            if (context != null) {
                icon = ResourcesCompat.getDrawable(context.resources, iconId, context.theme)?.apply {
                    setBounds(0, 0, intrinsicWidth, intrinsicHeight)
                }
            }
        }
    }

    /** Places the keys of a row next to each other without gaps, the outer keys catching touches next to them */
    private fun layOutRow(row: List<Key>) {
        var x = 0
        row.forEach {
            it.gap = 0
            it.x = x
            x += it.width
            it.edgeFlags = 0
        }
        row.first().edgeFlags = EDGE_LEFT
        row.last().edgeFlags = row.last().edgeFlags or EDGE_RIGHT
    }
}
