/*
 * Copyright (C) 2013 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package vidyullekha.keyboard.keyboard.emoji

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import androidx.viewpager2.widget.ViewPager2
import vidyullekha.keyboard.latin.R
import vidyullekha.keyboard.latin.settings.Settings
import vidyullekha.keyboard.latin.utils.ResourceUtils
import kotlin.math.max
import kotlin.math.roundToInt

internal class EmojiLayoutParams(context: Context) {
    private val emojiListBottomMargin: Int
    val emojiKeyboardHeight: Int
    private val emojiCategoryPageIdViewHeight: Int
    val bottomRowKeyboardHeight: Int

    init {
        val res = context.resources
        val sv = Settings.getValues()
        val imeHeight = ResourceUtils.getSecondaryKeyboardHeight(context, sv)
        val compact = ResourceUtils.getCompactKeyboardHeight(res, sv)

        val keyVerticalGap = (res.getFraction(R.fraction.config_key_vertical_gap_holo,
            compact, compact) * sv.mKeyGapScale).toInt()
        val bottomPadding = (res.getFraction(R.fraction.config_keyboard_bottom_padding_holo,
            compact, compact) * sv.mBottomPaddingScale).toInt()
        val topPadding = res.getFraction(R.fraction.config_keyboard_top_padding_holo,
            compact, compact).toInt()
        val compactBase = compact - bottomPadding - topPadding + keyVerticalGap
        val pin = ResourceUtils.getPinnedBottomRowHeight(compactBase, sv.mBottomRowScale)
        val bottomStrip = pin + bottomPadding - keyVerticalGap
        bottomRowKeyboardHeight = max(1, pin - keyVerticalGap)

        val pageIdHeight = res.getDimension(R.dimen.config_emoji_category_page_id_height)
        emojiCategoryPageIdViewHeight = pageIdHeight.toInt()
        val offset = (1.25f * res.displayMetrics.density * sv.mKeyboardHeightScale).roundToInt()
        val emojiListHeight = imeHeight - bottomStrip + offset
        emojiListBottomMargin = 0
        emojiKeyboardHeight = emojiListHeight - emojiCategoryPageIdViewHeight - emojiListBottomMargin
    }

    fun setEmojiListProperties(vp: ViewPager2) {
        val lp = vp.layoutParams as LinearLayout.LayoutParams
        lp.height = emojiKeyboardHeight
        lp.bottomMargin = emojiListBottomMargin
        vp.layoutParams = lp
    }

    fun setCategoryPageIdViewProperties(v: View) {
        val lp = v.layoutParams as LinearLayout.LayoutParams
        lp.height = emojiCategoryPageIdViewHeight
        v.layoutParams = lp
    }
}
