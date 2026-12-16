package org.fossify.keyboard.helpers

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.core.content.res.ResourcesCompat
import org.fossify.keyboard.R
import org.fossify.keyboard.helpers.MyKeyboard.Companion.EDGE_LEFT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_ARROW_LEFT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_ARROW_RIGHT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_CAPS_LOCK
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_ENTER
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_SHIFT
import org.fossify.keyboard.helpers.MyKeyboard.Companion.KEYCODE_SPACE
import org.fossify.keyboard.helpers.MyKeyboard.Key
import kotlin.math.roundToInt

/**
 * Extra keys for letter layouts on tablets, where there is room for them:
 * a Caps Lock key at the start of the row above the Shift row and left/right arrow keys before the Enter key.
 */
object TabletKeys {
    // the extra keys are added on screens at least this wide
    private const val TABLET_MIN_SMALLEST_WIDTH_DP = 600
    private const val CAPS_LOCK_KEY_WIDTH_FACTOR = 1.5f
    private const val ARROW_KEY_WIDTH_PERCENT = 0.08f
    private const val MIN_SPACE_KEY_WIDTH_PERCENT = 0.15f

    fun isTablet(context: Context): Boolean {
        return context.resources.configuration.smallestScreenWidthDp >= TABLET_MIN_SMALLEST_WIDTH_DP
    }

    fun addTo(keyboard: MyKeyboard, context: Context) {
        val keys = keyboard.mKeys ?: return
        val rows = keys.groupBy { it.y }.toSortedMap().values.map { row -> row.sortedBy { it.x } }
        // layouts without a Shift key, like Arabic or Hebrew, get the arrow keys but no Caps Lock key
        val shiftRowIndex = rows.indexOfFirst { row -> row.any { it.code == KEYCODE_SHIFT } }
        keyboard.mKeys = rows.flatMapIndexed { index, row ->
            when (index) {
                shiftRowIndex - 1 -> addCapsLockKey(keyboard, context, row)
                rows.lastIndex -> addArrowKeys(keyboard, context, row)
                else -> row
            }
        }.toMutableList()
    }

    private fun addCapsLockKey(keyboard: MyKeyboard, context: Context, row: List<Key>): List<Key> {
        val rowWidth = row.sumOf { it.gap + it.width }
        val capsLockIcon = R.drawable.ic_caps_underlined_vector
        val capsLockKey = createKey(keyboard, context, row.first(), KEYCODE_CAPS_LOCK, capsLockIcon).apply {
            width = (row.maxOf { it.width } * CAPS_LOCK_KEY_WIDTH_FACTOR).roundToInt()
            gap = 0
            edgeFlags = EDGE_LEFT
        }

        // shrink the existing keys so that the row keeps its width, without exceeding the screen width
        val scale = minOf(rowWidth, keyboard.mDisplayWidth).toFloat() / (rowWidth + capsLockKey.width)
        capsLockKey.width = (capsLockKey.width * scale).roundToInt()
        row.forEach {
            it.width = (it.width * scale).roundToInt()
            it.gap = (it.gap * scale).roundToInt()
        }
        row.first().edgeFlags = row.first().edgeFlags and EDGE_LEFT.inv()

        return layOutRow(listOf(capsLockKey) + row)
    }

    private fun addArrowKeys(keyboard: MyKeyboard, context: Context, row: List<Key>): List<Key> {
        val enterIndex = row.indexOfFirst { it.code == KEYCODE_ENTER }
        val spaceKey = row.firstOrNull { it.code == KEYCODE_SPACE }
        if (enterIndex == -1 || spaceKey == null) {
            return row
        }

        // all keys apart from Space and Enter get the width of an arrow key, Space takes up the rest
        val displayWidth = keyboard.mDisplayWidth
        val arrowWidth = (displayWidth * ARROW_KEY_WIDTH_PERCENT).roundToInt()
        val enterKey = row[enterIndex]
        // the existing keys apart from Space and Enter, plus the two arrow keys
        val narrowKeyCount = row.size
        val spaceWidth = displayWidth - enterKey.width - narrowKeyCount * arrowWidth
        if (spaceWidth < displayWidth * MIN_SPACE_KEY_WIDTH_PERCENT) {
            return row
        }

        row.forEach {
            it.gap = 0
            if (it !== spaceKey && it !== enterKey) {
                it.width = arrowWidth
            }
        }
        spaceKey.width = spaceWidth
        val arrowKeys = listOf(
            createKey(keyboard, context, enterKey, KEYCODE_ARROW_LEFT, R.drawable.ic_keyboard_arrow_left_vector),
            createKey(keyboard, context, enterKey, KEYCODE_ARROW_RIGHT, R.drawable.ic_keyboard_arrow_right_vector)
        ).onEach {
            it.width = arrowWidth
            it.gap = 0
            it.repeatable = true
        }

        return layOutRow(row.take(enterIndex) + arrowKeys + row.drop(enterIndex))
    }

    private fun createKey(
        keyboard: MyKeyboard,
        context: Context,
        rowKey: Key,
        code: Int,
        @DrawableRes iconId: Int
    ): Key {
        val row = MyKeyboard.Row(keyboard).apply { defaultHeight = rowKey.height }
        return Key(row).apply {
            this.code = code
            y = rowKey.y
            icon = ResourcesCompat.getDrawable(context.resources, iconId, context.theme)?.apply {
                setBounds(0, 0, intrinsicWidth, intrinsicHeight)
            }
        }
    }

    private fun layOutRow(row: List<Key>): List<Key> {
        var x = 0
        row.forEach {
            x += it.gap
            it.x = x
            x += it.width
        }
        return row
    }
}
