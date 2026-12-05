// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.keyboard.internal.keyboard_parser

import android.content.Context
import android.content.res.Configuration
import vidyullekha.keyboard.latin.utils.Log
import vidyullekha.keyboard.keyboard.Key
import vidyullekha.keyboard.keyboard.Key.KeyParams
import vidyullekha.keyboard.keyboard.KeyboardElement
import vidyullekha.keyboard.keyboard.internal.KeyboardParams
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.KeyData
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.KeyLabel
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.KeyType
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.SimplePopups
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.TextKeyData
import vidyullekha.keyboard.latin.brahmic.BrahmicInputMode
import vidyullekha.keyboard.latin.brahmic.BrahmicUiState
import vidyullekha.keyboard.latin.brahmic.BrahmicVowelRemap
import vidyullekha.keyboard.latin.common.Constants
import vidyullekha.keyboard.latin.common.isEmoji
import vidyullekha.keyboard.latin.define.DebugFlags
import vidyullekha.keyboard.latin.settings.Settings
import vidyullekha.keyboard.latin.utils.LayoutType
import vidyullekha.keyboard.latin.utils.POPUP_KEYS_LAYOUT
import vidyullekha.keyboard.latin.utils.POPUP_KEYS_NUMBER
import vidyullekha.keyboard.latin.utils.replaceFirst
import vidyullekha.keyboard.latin.utils.splitAt
import vidyullekha.keyboard.latin.utils.sumOf
import kotlin.math.abs
import kotlin.math.min

/**
 * Abstract parser class that handles creation of keyboard from [KeyData] arranged in rows,
 * provided by the extending class.
 *
 * Functional keys are pre-defined and can't be changed, with exception of comma, period and similar
 * keys in symbol layouts.
 * By default, all normal keys have the same width and flags, which may cause issues with the
 * requirements of certain non-latin languages.
 */
class KeyboardParser(private val params: KeyboardParams, private val context: Context) {
    private val defaultLabelFlags = when {
        params.mId.element.isAlphabet -> params.mLocaleKeyboardInfos.labelFlags
        // reproduce the no-hints in symbol layouts
        // todo: add setting? or put it in TextKeyData to happen only if no label flags specified explicitly?
        params.mId.element.isAlphaOrSymbol -> Key.LABEL_FLAGS_DISABLE_HINT_LABEL
        else -> 0
    }

    fun parseLayout(): ArrayList<ArrayList<KeyParams>> {
        params.readAttributes(context, null)
        if (params.mId.element.isAlphabet) {
            if (Settings.getValues().mBrahmicInputMode == BrahmicInputMode.GLYPHIC.ordinal) {
                BrahmicUiState.clearPairedVowels()
            } else {
                val slots = LayoutParser.brahmicVowelSlots(params, context)
                val followContext = params.mId.brahmicDependentVowels != null
                val remap = if (followContext) {
                    BrahmicVowelRemap.build(slots, params.mId.brahmicDependentVowels!!)
                } else {
                    BrahmicVowelRemap.build(slots, false)
                }
                if (followContext) params.mBrahmicVowelRemap = remap
                // labels-off still publishes slots so the rewriter can map easy→contextual
                // and hard→opposite without changing what the keys show
                BrahmicUiState.setLayoutVowels(remap.pairedCodePoints, slots, followContext)
            }
        }

        // todo: maybe determine layoutType earlier, and to less stuff based on elementId
        val layoutType = when (params.mId.element) {
            KeyboardElement.SYMBOLS -> LayoutType.SYMBOLS
            KeyboardElement.SYMBOLS_SHIFTED -> LayoutType.MORE_SYMBOLS
            KeyboardElement.PHONE -> LayoutType.PHONE
            KeyboardElement.PHONE_SYMBOLS -> LayoutType.PHONE_SYMBOLS
            KeyboardElement.NUMBER -> LayoutType.NUMBER
            KeyboardElement.NUMPAD -> if (Settings.getValues().mDisplayOrientation == Configuration.ORIENTATION_LANDSCAPE)
                LayoutType.NUMPAD_LANDSCAPE else LayoutType.NUMPAD
            KeyboardElement.DPAD -> LayoutType.DPAD
            KeyboardElement.EMOJI_BOTTOM_ROW -> LayoutType.EMOJI_BOTTOM
            KeyboardElement.CLIPBOARD_BOTTOM_ROW -> LayoutType.CLIPBOARD_BOTTOM
            else -> LayoutType.MAIN
        }
        val baseKeys = LayoutParser.parseLayout(layoutType, params, context)
        val keysInRows = createRows(baseKeys)
        applyRowHeights(keysInRows)
        return keysInRows
    }

    /**
     * Pin the spacebar row to the compact 4-row slot, then split leftover height among the rows
     * above. Remainder pixels from division go to the top content row so the spacebar does not move.
     */
    private fun applyRowHeights(keysInRows: ArrayList<ArrayList<KeyParams>>) {
        val rows = keysInRows.filter { it.isNotEmpty() }
        if (rows.isEmpty() || params.mBaseHeight <= 0) return
        val pinBottom = params.mId.element.takesFunctionalKeys || params.mId.element.isBottomRow
        if (params.mId.element.isBottomRow) {
            params.mTopPadding = 0
            params.mBaseHeight = params.mPinnedBottomRowHeight
            params.mOccupiedHeight = params.mPinnedBottomRowHeight + params.mBottomPadding - params.mVerticalGap
        }
        val n = rows.size
        val slots = IntArray(n)
        if (pinBottom && n == 1) {
            slots[0] = params.mBaseHeight
        } else if (pinBottom && n >= 2) {
            val minContent = n - 1
            val bottom = min(params.mPinnedBottomRowHeight, params.mBaseHeight - minContent)
            val remaining = params.mBaseHeight - bottom
            val content = remaining / (n - 1)
            val remainder = remaining - content * (n - 1)
            for (i in 0 until n - 1) {
                slots[i] = content + if (i == 0) remainder else 0
            }
            slots[n - 1] = bottom
        } else {
            val each = params.mBaseHeight / n
            val remainder = params.mBaseHeight - each * n
            for (i in 0 until n) {
                slots[i] = each + if (i == 0) remainder else 0
            }
        }
        var index = 0
        keysInRows.forEach { row ->
            if (row.isEmpty()) return@forEach
            val relative = slots[index].toFloat() / params.mBaseHeight
            row.forEach { it.mHeight = relative }
            index++
        }
    }

    private fun createRows(baseKeys: MutableList<MutableList<KeyData>>): ArrayList<ArrayList<KeyParams>> {
        // add padding for number layouts in landscape mode (maybe do it some other way later)
        val element = params.mId.element
        if (element.isNumberLayout && element != KeyboardElement.NUMPAD
                && context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            params.mLeftPadding = (params.mOccupiedWidth * 0.1f).toInt()
            params.mRightPadding = (params.mOccupiedWidth * 0.1f).toInt()
            params.mBaseWidth = params.mOccupiedWidth - params.mLeftPadding - params.mRightPadding
        }

        val numberRow = getNumberRow()
        addNumberRowOrPopupKeys(baseKeys, numberRow)
        if (element.isAlphabet)
            addSymbolPopupKeys(baseKeys)
        if (element.isAlphaOrSymbol && params.mId.numberRowEnabled) {
            val newLabelFlags = defaultLabelFlags or
                    if (Settings.getValues().mShowNumberRowHints) 0 else Key.LABEL_FLAGS_DISABLE_HINT_LABEL
            baseKeys.add(0, numberRow.mapTo(mutableListOf()) { it.copy(newLabelFlags = newLabelFlags) })
        }
        if (!params.mAllowRedundantPopupKeys)
            params.baseKeys = baseKeys.flatMap { row -> row.map { it.toKeyParams(params) } }

        val allFunctionalKeys = LayoutParser.parseLayout(LayoutType.FUNCTIONAL, params, context)
        adjustBottomFunctionalRowAndBaseKeys(allFunctionalKeys, baseKeys)

        if (allFunctionalKeys.none { it.singleOrNull()?.isKeyPlaceholder() == true })
            // add a placeholder so splitAt does what we really want
            allFunctionalKeys.add(0, mutableListOf(TextKeyData(type = KeyType.PLACEHOLDER)))

        val (functionalKeysTop, functionalKeysBottom) = allFunctionalKeys.splitAt { it.singleOrNull()?.isKeyPlaceholder() == true }

        // offset for bottom, relevant for getting correct functional key rows
        val bottomIndexOffset = baseKeys.size - functionalKeysBottom.size

        val functionalKeys = mutableListOf<Pair<List<KeyParams>, List<KeyParams>>>()
        val baseKeyParams = baseKeys.mapIndexed { i, it ->
            val row: List<KeyData> = if (element.isAlphaOrSymbol && i == baseKeys.lastIndex - 1 && params.setTabletExtraKeys) {
                // add bottom row extra keys
                val tabletExtraKeys = params.mLocaleKeyboardInfos.getTabletExtraKeys(element)
                tabletExtraKeys.first + it + tabletExtraKeys.second
            } else {
                it
            }

            // build list of functional keys of same size as baseKeys
            val functionalKeysFromTop = functionalKeysTop.getOrNull(i) ?: emptyList()
            val functionalKeysFromBottom = functionalKeysBottom.getOrNull(i - bottomIndexOffset) ?: emptyList()
            functionalKeys.add(getFunctionalKeysBySide(functionalKeysFromTop, functionalKeysFromBottom))

            row.map { key ->
                val extraFlags = if (key.label.length > 2 && key.label.codePointCount(0, key.label.length) > 2 && !isEmoji(key.label))
                        Key.LABEL_FLAGS_AUTO_X_SCALE
                    else 0
                if (DebugFlags.DEBUG_ENABLED)
                    Log.d(TAG, "adding key ${key.label}, ${key.code}")
                key.toKeyParams(params, defaultLabelFlags or extraFlags)
            }
        }
        return setReasonableWidths(baseKeyParams, functionalKeys)
    }

    /** interprets key width -1, adjusts row size to nicely fit on screen, adds spacers if necessary */
    private fun setReasonableWidths(bassKeyParams: List<List<KeyParams>>, functionalKeys: List<Pair<List<KeyParams>, List<KeyParams>>>): ArrayList<ArrayList<KeyParams>> {
        val keysInRows = ArrayList<ArrayList<KeyParams>>()
        // expand width = -1 keys and make sure rows fit on screen, insert spacers if necessary
        bassKeyParams.forEachIndexed { i, keys ->
            val (functionalKeysLeft, functionalKeysRight) = functionalKeys[i]
            // sum up width, excluding -1 elements (put those in a separate list)
            val varWidthKeys = mutableListOf<KeyParams>()
            var totalWidth = 0f
            val allKeys = (functionalKeysLeft + keys + functionalKeysRight)
            allKeys.forEach {
                if (it.mWidth == -1f) varWidthKeys.add(it)
                else totalWidth += it.mWidth
            }

            // set width for varWidthKeys
            if (varWidthKeys.isNotEmpty()) {
                val width = if (totalWidth + varWidthKeys.size * params.mDefaultKeyWidth > 1)
                    params.mDefaultKeyWidth // never go below default width
                else (1f - totalWidth) / varWidthKeys.size // split remaining space evenly
                varWidthKeys.forEach { it.mWidth = width }

                // re-calculate total width
                totalWidth = allKeys.sumOf { it.mWidth }
            }

            // re-scale total width, or add spacers (or do nothing if totalWidth is near 1)
            if (totalWidth < 0.9999f) { // add spacers
                val spacerWidth = (1f - totalWidth) / 2
                val paramsRow = ArrayList<KeyParams>(functionalKeysLeft + KeyParams.newSpacer(params, spacerWidth) + keys +
                        KeyParams.newSpacer(params, spacerWidth) + functionalKeysRight)
                keysInRows.add(paramsRow)
            } else {
                if (totalWidth > 1.0001f) { // re-scale total width
                    val normalKeysWith = keys.sumOf { it.mWidth }
                    val functionalKeysWidth = totalWidth - normalKeysWith
                    val scaleFactor = (1f - functionalKeysWidth) / normalKeysWith
                    // re-scale normal  keys if factor is > 0.82, otherwise re-scale all keys
                    if (scaleFactor > 0.82f) keys.forEach { it.mWidth *= scaleFactor }
                    else allKeys.forEach { it.mWidth /= totalWidth }
                }
                keysInRows.add(ArrayList(allKeys))
            }
        }

        // adjust last normal row key widths to be aligned with row above, assuming a reasonably close-to-default alpha / symbol layout
        // like in original layouts, e.g. for nordic and swiss layouts
        val element = params.mId.element
        if (element.takesFunctionalKeys && bassKeyParams.size >= 3 && bassKeyParams.last().isEmpty()) {
            val lastNormalRow = bassKeyParams[bassKeyParams.lastIndex - 1]
            val rowAboveLast = bassKeyParams[bassKeyParams.lastIndex - 2]
            val lastNormalRowKeyWidth = lastNormalRow.first().mWidth
            val rowAboveLastNormalRowKeyWidth = rowAboveLast.first().mWidth
            if (lastNormalRowKeyWidth > rowAboveLastNormalRowKeyWidth + 0.0001f
                && lastNormalRowKeyWidth / rowAboveLastNormalRowKeyWidth <= 1.1f
                && lastNormalRow.none { it.isSpacer } && rowAboveLast.none { it.isSpacer }
                && lastNormalRow.all { it.mWidth == lastNormalRowKeyWidth }
                && rowAboveLast.all { it.mWidth == rowAboveLastNormalRowKeyWidth }
            ) {
                val numberOfKeysInLast = lastNormalRow.count { it.mBackgroundType == Key.BACKGROUND_TYPE_NORMAL }
                val widthBefore = numberOfKeysInLast * lastNormalRowKeyWidth
                val widthAfter = numberOfKeysInLast * rowAboveLastNormalRowKeyWidth
                val spacerWidth = (widthBefore - widthAfter) / 2
                lastNormalRow.forEach { if (it.mBackgroundType == Key.BACKGROUND_TYPE_NORMAL) it.mWidth = rowAboveLastNormalRowKeyWidth }
                val lastNormalFullRow = keysInRows[keysInRows.lastIndex - 1]
                lastNormalFullRow.add(lastNormalFullRow.indexOfFirst { it == lastNormalRow.first() }, KeyParams.newSpacer(params, spacerWidth))
                lastNormalFullRow.add(lastNormalFullRow.indexOfLast { it == lastNormalRow.last() } + 1, KeyParams.newSpacer(params, spacerWidth))
            }
        }
        keysInRows.forEach { centerSpacebar(it) }
        return keysInRows
    }

    /**
     * Keeps the space key centered by moving width from the heavier side of the row to the
     * lighter side. Extra keys such as language switch only appear on one side and would otherwise
     * shove the bar off-center. Keys on the heavy side are never shrunk below the default key width.
     */
    private fun centerSpacebar(row: ArrayList<KeyParams>) {
        val spaceIndex = row.indexOfFirst { !it.isSpacer && it.mCode == Constants.CODE_SPACE }
        if (spaceIndex < 0) return
        val leftKeys = row.subList(0, spaceIndex).filter { !it.isSpacer }
        val rightKeys = row.subList(spaceIndex + 1, row.size).filter { !it.isSpacer }
        if (leftKeys.isEmpty() || rightKeys.isEmpty()) return
        val left = row.take(spaceIndex).sumOf { it.mWidth }
        val right = row.drop(spaceIndex + 1).sumOf { it.mWidth }
        val transfer = abs(left - right) / 2f
        if (transfer < 0.001f) return
        val heavy = if (left > right) leftKeys else rightKeys
        val light = if (left > right) rightKeys else leftKeys
        val heavySum = heavy.sumOf { it.mWidth }
        val lightSum = light.sumOf { it.mWidth }
        val available = heavySum - heavy.size * params.mDefaultKeyWidth
        val actual = min(transfer, available)
        if (actual <= 0.001f || heavySum < 0.001f || lightSum < 0.001f) return
        val heavyFactor = (heavySum - actual) / heavySum
        val lightFactor = (lightSum + actual) / lightSum
        heavy.forEach { it.mWidth *= heavyFactor }
        light.forEach { it.mWidth *= lightFactor }
    }

    /**
     *  adds / removes keys to the bottom row
     *  assumes a close-to-default bottom row consisting only of functional keys
     *  does nothing if not isAlphaOrSymbolKeyboard or assumptions not met
     *  adds an empty row to baseKeys, to have a baseKey row for the bottom functional row
     */
    private fun adjustBottomFunctionalRowAndBaseKeys(allFunctionalKeys: MutableList<MutableList<KeyData>>, baseKeys: MutableList<MutableList<KeyData>>) {
        val functionalKeysBottom = allFunctionalKeys.lastOrNull() ?: return
        if (!params.mId.element.takesFunctionalKeys || functionalKeysBottom.isEmpty() || functionalKeysBottom.any { it.isKeyPlaceholder() })
            return
        // replace comma / period if 2 keys in normal bottom row
        if (baseKeys.last().size == 2) {
            val newComma = baseKeys.last()[0]
            functionalKeysBottom.replaceFirst(
                { it.label == KeyLabel.COMMA || it.groupId == KeyData.GROUP_COMMA},
                { newComma.copy(newGroupId = 1, newType = newComma.type, newLabelFlags = it.labelFlags or newComma.labelFlags) }
            )
            val newPeriod = baseKeys.last()[1]
            functionalKeysBottom.replaceFirst(
                { it.label == KeyLabel.PERIOD || it.groupId == KeyData.GROUP_PERIOD},
                { newPeriod.copy(newGroupId = 2, newType = newPeriod.type, newLabelFlags = it.labelFlags or newPeriod.labelFlags) }
            )
            baseKeys.removeAt(baseKeys.lastIndex)
        }
        // add zwnj key next to space if necessary
        val spaceIndex = functionalKeysBottom.indexOfFirst { it.label == KeyLabel.SPACE && it.width <= 0 } // width could be 0 or -1
        if (spaceIndex >= 0) {
            if (params.mLocaleKeyboardInfos.hasZwnjKey && params.mId.element.isAlphabet) {
                functionalKeysBottom.add(spaceIndex + 1, TextKeyData(label = KeyLabel.ZWNJ))
            }
        }
        baseKeys.add(mutableListOf())
    }

    // ideally we would get all functional keys in a nice list of pairs from the start, but at least it works...
    private fun getFunctionalKeysBySide(functionalKeysFromTop: List<KeyData>, functionalKeysFromBottom: List<KeyData>): Pair<List<KeyParams>, List<KeyParams>> {
        val (functionalKeysFromTopLeft, functionalKeysFromTopRight) = functionalKeysFromTop.splitAt { it.isKeyPlaceholder() }
        val (functionalKeysFromBottomLeft, functionalKeysFromBottomRight) = functionalKeysFromBottom.splitAt { it.isKeyPlaceholder() }
        // functional keys from top rows are the outermost, if there are some in the same row
        functionalKeysFromTopLeft.addAll(functionalKeysFromBottomLeft)
        functionalKeysFromBottomRight.addAll(functionalKeysFromTopRight)
        val functionalKeysLeft = functionalKeysFromTopLeft.map { it.toKeyParams(params) }
        val functionalKeysRight = functionalKeysFromBottomRight.map { it.toKeyParams(params) }
        return functionalKeysLeft to functionalKeysRight
    }

    private fun addNumberRowOrPopupKeys(baseKeys: MutableList<MutableList<KeyData>>, numberRow: MutableList<KeyData>) {
        if (!params.mId.numberRowEnabled && params.mId.numberRowInSymbols && params.mId.element == KeyboardElement.SYMBOLS) {
            // replace first symbols row with number row, but use the labels as popupKeys
            val numberRowCopy = numberRow.toMutableList()
            numberRowCopy.forEachIndexed { index, keyData -> keyData.popup.symbol = baseKeys[0].getOrNull(index)?.label }
            baseKeys[0] = numberRowCopy
        } else if (!params.mId.numberRowEnabled && params.mId.element.isAlphabet && !hasBuiltInNumbers()) {
            if (baseKeys[0].any { it.popup.main != null || !it.popup.relevant.isNullOrEmpty() } // first row of baseKeys has any layout popup key
                && params.mPopupKeyHintOrder.let {
                    val layout = it.indexOf(POPUP_KEYS_LAYOUT)
                    val number = it.indexOf(POPUP_KEYS_NUMBER)
                    layout != -1 && layout < number // layout before number label
                }
            ) {
                // remove number from labels, to avoid awkward mix of numbers and others caused by layout popup keys
                params.mPopupKeyHintOrder.remove(POPUP_KEYS_NUMBER)
            }
            // add number to the first row
            baseKeys.first().forEachIndexed { index, keyData -> keyData.popup.numberLabel = numberRow.getOrNull(index)?.label }
        }
    }

    private fun addSymbolPopupKeys(baseKeys: MutableList<MutableList<KeyData>>) {
        val layout = LayoutParser.parseLayout(LayoutType.SYMBOLS, params, context)
        layout.forEachIndexed { i, row ->
            val baseRow = baseKeys.getOrNull(i) ?: return@forEachIndexed
            row.forEachIndexed { j, key ->
                baseRow.getOrNull(j)?.popup?.symbol = key.label
            }
        }
    }

    private fun getNumberRow(): MutableList<KeyData> {
        val row = LayoutParser.parseLayout(LayoutType.NUMBER_ROW, params, context).first()
        val localizedNumbers = params.mLocaleKeyboardInfos.localizedNumberKeys
        if (localizedNumbers?.size != 10) return row
        if (Settings.getValues().mLocalizedNumberRow) {
            // replace 0-9 with localized numbers, and move latin number into popup
            for (i in row.indices) {
                val key = row[i]
                val number = key.label.toIntOrNull() ?: continue
                when (number) {
                    0 -> row[i] = key.copy(newLabel = localizedNumbers[9], newCode = KeyCode.UNSPECIFIED, newPopup = SimplePopups(listOf(key.label)).merge(key.popup))
                    in 1..9 -> row[i] = key.copy(newLabel = localizedNumbers[number - 1], newCode = KeyCode.UNSPECIFIED, newPopup = SimplePopups(listOf(key.label)).merge(key.popup))
                }
            }
        } else {
            // add localized numbers to popups on 0-9
            for (i in row.indices) {
                val key = row[i]
                val number = key.label.toIntOrNull() ?: continue
                when (number) {
                    0 -> row[i] = key.copy(newPopup = SimplePopups(listOf(localizedNumbers[9])).merge(key.popup))
                    in 1..9 -> row[i] = key.copy(newPopup = SimplePopups(listOf(localizedNumbers[number - 1])).merge(key.popup))
                }
            }
        }
        return row
    }

    // some layouts have numbers hardcoded in the main layout (pcqwerty as keys, and others as popups)
    private fun hasBuiltInNumbers() = when (params.mId.subtype.mainLayoutName) {
        "pcqwerty" -> true
        "lao", "thai", "korean_sebeolsik_390", "korean_sebeolsik_final" -> params.mPopupKeyOrder.contains(POPUP_KEYS_LAYOUT)
        else -> false
    }

    companion object {
        private const val TAG = "KeyboardParser"
    }

}
