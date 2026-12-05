// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.keyboard

import vidyullekha.keyboard.latin.utils.ResourceUtils
import kotlin.test.Test
import kotlin.test.assertEquals

class KeyboardSizingTest {
    @Test
    fun effectiveLetterKeyHeightCapsTallSymbolsAndDampensExtraRows() {
        // Tall 3-row Symbols caps at compact 4-row reference height
        assertEquals(55, KeyboardView.computeEffectiveLetterKeyHeight(69, 55))
        // Compact 4-row EN matches reference height
        assertEquals(55, KeyboardView.computeEffectiveLetterKeyHeight(55, 55))
        // 5-row TA and 6-row HI dampen gently rather than shrinking linearly
        assertEquals(52, KeyboardView.computeEffectiveLetterKeyHeight(49, 55))
        assertEquals(45, KeyboardView.computeEffectiveLetterKeyHeight(37, 55))
        // Non-main keyboards (ref = 0) pass actual height through unchanged
        assertEquals(62, KeyboardView.computeEffectiveLetterKeyHeight(62, 0))
    }

    @Test
    fun pinnedBottomRowAndTallScaleMatchGboardCalibration() {
        assertEquals(1.15f, ResourceUtils.TALL_KEYBOARD_HEIGHT_SCALE)
        // Compact base 257px * 0.90 / 4 = 58px pinned bottom slot regardless of tall vs compact
        assertEquals(58, ResourceUtils.getPinnedBottomRowHeight(257, 0.90f))
    }
}
