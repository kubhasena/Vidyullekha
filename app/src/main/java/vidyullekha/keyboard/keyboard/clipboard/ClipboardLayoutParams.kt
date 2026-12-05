// SPDX-License-Identifier: GPL-3.0-only

package vidyullekha.keyboard.keyboard.clipboard

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import vidyullekha.keyboard.latin.R
import vidyullekha.keyboard.latin.settings.Settings
import vidyullekha.keyboard.latin.utils.ResourceUtils
import kotlin.math.max
import kotlin.math.roundToInt

class ClipboardLayoutParams(ctx: Context) {

    private val keyVerticalGap: Int
    private val keyHorizontalGap: Int
    private val listHeight: Int
    val bottomRowKeyboardHeight: Int

    init {
        val res = ctx.resources
        val sv = Settings.getValues()
        val imeHeight = ResourceUtils.getSecondaryKeyboardHeight(ctx, sv)
        val compact = ResourceUtils.getCompactKeyboardHeight(res, sv)
        val defaultKeyboardWidth = ResourceUtils.getKeyboardWidth(ctx, sv)

        keyVerticalGap = (res.getFraction(R.fraction.config_key_vertical_gap_holo,
            compact, compact) * sv.mKeyGapScale).toInt()
        keyHorizontalGap = (res.getFraction(R.fraction.config_key_horizontal_gap_holo,
            defaultKeyboardWidth, defaultKeyboardWidth) * sv.mKeyGapScale).toInt()
        val bottomPadding = (res.getFraction(R.fraction.config_keyboard_bottom_padding_holo,
                compact, compact) * sv.mBottomPaddingScale).toInt()
        val topPadding = res.getFraction(R.fraction.config_keyboard_top_padding_holo,
                compact, compact).toInt()
        val compactBase = compact - bottomPadding - topPadding + keyVerticalGap
        val pin = ResourceUtils.getPinnedBottomRowHeight(compactBase, sv.mBottomRowScale)
        val bottomStrip = pin + bottomPadding - keyVerticalGap
        bottomRowKeyboardHeight = max(1, pin - keyVerticalGap)
        val offset = (1.25f * res.displayMetrics.density * sv.mKeyboardHeightScale).roundToInt()
        listHeight = imeHeight - bottomStrip + offset
    }

    fun setListProperties(recycler: RecyclerView) {
        (recycler.layoutParams as FrameLayout.LayoutParams).apply {
            height = listHeight
            recycler.layoutParams = this
        }
    }

    fun setItemProperties(view: View) {
        (view.layoutParams as RecyclerView.LayoutParams).apply {
            topMargin = keyHorizontalGap / 2
            bottomMargin = keyVerticalGap / 2
            marginStart = keyHorizontalGap / 2
            marginEnd = keyHorizontalGap / 2
            view.layoutParams = this
        }
    }
}
