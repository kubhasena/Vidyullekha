// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.latin.backup

import android.annotation.SuppressLint
import android.content.SharedPreferences
import vidyullekha.keyboard.keyboard.KeyboardActionListener
import vidyullekha.keyboard.latin.brahmic.BrahmicInputMode
import vidyullekha.keyboard.latin.settings.DebugSettings
import vidyullekha.keyboard.latin.settings.Settings
import vidyullekha.keyboard.latin.utils.ToolbarMode
import vidyullekha.keyboard.latin.utils.defaultClipboardToolbarPref
import vidyullekha.keyboard.latin.utils.defaultPinnedToolbarPref
import vidyullekha.keyboard.latin.utils.defaultToolbarPref
import vidyullekha.keyboard.latin.utils.upgradeToolbarPrefString

enum class PrefValueType {
    BOOLEAN,
    INT,
    LONG,
    FLOAT,
    STRING,
    STRING_SET,
}

sealed interface ResolvedPref {
    data class Exact(val valueType: PrefValueType, val value: Any) : ResolvedPref
    data class Coerced(val valueType: PrefValueType, val value: Any) : ResolvedPref
    data object Skipped : ResolvedPref
}

object BackupPrefSchema {
    val EXCLUDED_KEYS = setOf(
        Settings.PREF_LIBRARY_CHECKSUM,
    )

    private val exactTypes: Map<String, PrefValueType> = mapOf(
        // Appearance & theme
        Settings.PREF_THEME_STYLE to PrefValueType.STRING,
        Settings.PREF_ICON_STYLE to PrefValueType.STRING,
        Settings.PREF_THEME_COLORS to PrefValueType.STRING,
        Settings.PREF_THEME_COLORS_NIGHT to PrefValueType.STRING,
        Settings.PREF_THEME_KEY_BORDERS to PrefValueType.BOOLEAN,
        Settings.PREF_THEME_DAY_NIGHT to PrefValueType.BOOLEAN,
        Settings.PREF_NAVBAR_COLOR to PrefValueType.BOOLEAN,
        Settings.PREF_FONT_SCALE to PrefValueType.FLOAT,
        Settings.PREF_SPACEBAR_HEIGHT_SCALE to PrefValueType.FLOAT,
        Settings.PREF_HINT_FONT_SCALE to PrefValueType.FLOAT,
        Settings.PREF_EMOJI_FONT_SCALE to PrefValueType.FLOAT,
        Settings.PREF_EMOJI_KEY_FIT to PrefValueType.BOOLEAN,
        Settings.PREF_EMOJI_SKIN_TONE to PrefValueType.STRING,
        Settings.PREF_SPACE_BAR_TEXT to PrefValueType.STRING,

        // Toolbar & custom icons
        Settings.PREF_CUSTOM_ICON_NAMES to PrefValueType.STRING,
        Settings.PREF_TOOLBAR_CUSTOM_KEY_CODES to PrefValueType.STRING,
        Settings.PREF_VARIABLE_TOOLBAR_DIRECTION to PrefValueType.BOOLEAN,
        Settings.PREF_QUICK_PIN_TOOLBAR_KEYS to PrefValueType.BOOLEAN,
        Settings.PREF_PINNED_TOOLBAR_KEYS to PrefValueType.STRING,
        Settings.PREF_TOOLBAR_KEYS to PrefValueType.STRING,
        Settings.PREF_AUTO_SHOW_TOOLBAR to PrefValueType.BOOLEAN,
        Settings.PREF_AUTO_HIDE_TOOLBAR to PrefValueType.BOOLEAN,
        Settings.PREF_CLIPBOARD_TOOLBAR_KEYS to PrefValueType.STRING,
        Settings.PREF_TOOLBAR_MODE to PrefValueType.STRING,
        Settings.PREF_TOOLBAR_HIDING_GLOBAL to PrefValueType.BOOLEAN,
        Settings.PREF_TOOLBAR_SWIPE_DOWN_TO_HIDE to PrefValueType.BOOLEAN,
        Settings.PREF_SHOW_ONLY_TOOLBAR_WITH_HARDWARE_KEYBOARD to PrefValueType.BOOLEAN,

        // Subtypes & languages
        Settings.PREF_ADDITIONAL_SUBTYPES to PrefValueType.STRING,
        Settings.PREF_ENABLED_SUBTYPES to PrefValueType.STRING,
        Settings.PREF_SELECTED_SUBTYPE to PrefValueType.STRING,
        Settings.PREF_SAVE_SUBTYPE_PER_APP to PrefValueType.BOOLEAN,

        // Typing, feedback & corrections
        Settings.PREF_AUTO_CAP to PrefValueType.BOOLEAN,
        Settings.PREF_VIBRATE_ON to PrefValueType.BOOLEAN,
        Settings.PREF_VIBRATE_IN_DND_MODE to PrefValueType.BOOLEAN,
        Settings.PREF_VIBRATION_DURATION_SETTINGS to PrefValueType.INT,
        Settings.PREF_SOUND_ON to PrefValueType.BOOLEAN,
        Settings.PREF_KEYPRESS_SOUND_VOLUME to PrefValueType.FLOAT,
        Settings.PREF_KEY_LONGPRESS_TIMEOUT to PrefValueType.INT,
        Settings.PREF_POPUP_ON to PrefValueType.BOOLEAN,
        Settings.PREF_AUTO_CORRECTION to PrefValueType.BOOLEAN,
        Settings.PREF_MORE_AUTO_CORRECTION to PrefValueType.BOOLEAN,
        Settings.PREF_AUTO_CORRECT_CONFIDENCE to PrefValueType.FLOAT,
        Settings.PREF_AUTOCORRECT_SHORTCUTS to PrefValueType.BOOLEAN,
        Settings.PREF_BACKSPACE_REVERTS_AUTOCORRECT to PrefValueType.BOOLEAN,
        Settings.PREF_AUTOCORRECT_CAPITALIZED_SUGGESTION to PrefValueType.BOOLEAN,
        Settings.PREF_CENTER_SUGGESTION_TEXT_TO_ENTER to PrefValueType.BOOLEAN,
        Settings.PREF_SHOW_SUGGESTIONS to PrefValueType.BOOLEAN,
        Settings.PREF_ALWAYS_SHOW_SUGGESTIONS to PrefValueType.BOOLEAN,
        Settings.PREF_ALWAYS_SHOW_SUGGESTIONS_EXCEPT_WEB_TEXT to PrefValueType.BOOLEAN,
        Settings.PREF_KEY_USE_PERSONALIZED_DICTS to PrefValueType.BOOLEAN,
        Settings.PREF_KEY_USE_DOUBLE_SPACE_PERIOD to PrefValueType.BOOLEAN,
        Settings.PREF_BLOCK_POTENTIALLY_OFFENSIVE to PrefValueType.BOOLEAN,
        Settings.PREF_BIGRAM_PREDICTIONS to PrefValueType.BOOLEAN,
        Settings.PREF_SUGGEST_PUNCTUATION to PrefValueType.BOOLEAN,
        Settings.PREF_PUNCTUATION_SUGGESTIONS to PrefValueType.STRING,
        Settings.PREF_SUGGEST_CLIPBOARD_CONTENT to PrefValueType.BOOLEAN,
        Settings.PREF_USE_CONTACTS to PrefValueType.BOOLEAN,
        Settings.PREF_USE_APPS to PrefValueType.BOOLEAN,
        Settings.PREF_ADD_TO_PERSONAL_DICTIONARY to PrefValueType.BOOLEAN,
        Settings.PREF_URL_DETECTION to PrefValueType.BOOLEAN,
        Settings.PREF_SPELLCHECK_SUGGEST to PrefValueType.BOOLEAN,
        Settings.PREF_DONT_SHOW_MISSING_DICTIONARY_DIALOG to PrefValueType.BOOLEAN,

        // Brahmic input
        Settings.PREF_BRAHMIC_INPUT_MODE to PrefValueType.INT,
        Settings.PREF_BRAHMIC_AYOGAVAHA_STRIP_VIRAMA to PrefValueType.BOOLEAN,
        Settings.PREF_BRAHMIC_NUKTA_PART_OF_CONSONANT to PrefValueType.BOOLEAN,
        Settings.PREF_BRAHMIC_VOWEL_LABELS to PrefValueType.BOOLEAN,

        // Emoji
        Settings.PREF_SUGGEST_EMOJIS to PrefValueType.BOOLEAN,
        Settings.PREF_INLINE_EMOJI_SEARCH to PrefValueType.BOOLEAN,
        Settings.PREF_SHOW_EMOJI_DESCRIPTIONS to PrefValueType.BOOLEAN,
        Settings.PREF_ENABLE_EMOJI_ALT_PHYSICAL_KEY to PrefValueType.BOOLEAN,
        Settings.PREF_EMOJI_MAX_SDK to PrefValueType.INT,
        Settings.PREF_RECENT_EMOJIS to PrefValueType.STRING,
        Settings.PREF_LAST_SHOWN_EMOJI_CATEGORY_ID to PrefValueType.INT,
        Settings.PREF_LAST_SHOWN_EMOJI_CATEGORY_PAGE_ID to PrefValueType.INT,

        // Layout keys & spacing
        Settings.PREF_SHOW_LANGUAGE_SWITCH_KEY to PrefValueType.BOOLEAN,
        Settings.PREF_LANGUAGE_SWITCH_KEY to PrefValueType.STRING,
        Settings.PREF_SHOW_EMOJI_KEY to PrefValueType.BOOLEAN,
        Settings.PREF_SHOW_DPAD_KEY to PrefValueType.BOOLEAN,
        Settings.PREF_ENABLE_SPLIT_KEYBOARD to PrefValueType.BOOLEAN,
        Settings.PREF_ENABLE_SPLIT_KEYBOARD_LANDSCAPE to PrefValueType.BOOLEAN,
        Settings.PREF_ENABLE_SPLIT_KEYBOARD_FOLDED to PrefValueType.BOOLEAN,
        Settings.PREF_ENABLE_SPLIT_KEYBOARD_FOLDED_LANDSCAPE to PrefValueType.BOOLEAN,
        Settings.PREF_SHOW_NUMBER_ROW to PrefValueType.BOOLEAN,
        Settings.PREF_SHOW_NUMBER_ROW_IN_SYMBOLS to PrefValueType.BOOLEAN,
        Settings.PREF_LOCALIZED_NUMBER_ROW to PrefValueType.BOOLEAN,
        Settings.PREF_SHOW_NUMBER_ROW_HINTS to PrefValueType.BOOLEAN,
        Settings.PREF_CUSTOM_CURRENCY_KEY to PrefValueType.STRING,
        Settings.PREF_SHOW_HINTS to PrefValueType.BOOLEAN,
        Settings.PREF_POPUP_KEYS_ORDER to PrefValueType.STRING,
        Settings.PREF_POPUP_KEYS_HINT_ORDER to PrefValueType.STRING,
        Settings.PREF_SHOW_POPUP_HINTS to PrefValueType.BOOLEAN,
        Settings.PREF_MORE_POPUP_KEYS to PrefValueType.STRING,
        Settings.PREF_SHOW_TLD_POPUP_KEYS to PrefValueType.BOOLEAN,
        Settings.PREF_REMOVE_REDUNDANT_POPUPS to PrefValueType.BOOLEAN,

        // Swipes, gestures, clipboard & misc
        Settings.PREF_SPACE_HORIZONTAL_SWIPE to PrefValueType.STRING,
        Settings.PREF_SPACE_VERTICAL_SWIPE to PrefValueType.STRING,
        Settings.PREF_DELETE_SWIPE to PrefValueType.BOOLEAN,
        Settings.PREF_SPACE_TO_CHANGE_LANG to PrefValueType.BOOLEAN,
        Settings.PREF_LANGUAGE_SWIPE_DISTANCE to PrefValueType.INT,
        Settings.PREF_TOUCHPAD_SENSITIVITY to PrefValueType.INT,
        Settings.PREF_TOUCHPAD_EDGE_SCROLL to PrefValueType.BOOLEAN,
        Settings.PREF_AUTOSPACE_AFTER_PUNCTUATION to PrefValueType.BOOLEAN,
        Settings.PREF_AUTOSPACE_AFTER_SUGGESTION to PrefValueType.BOOLEAN,
        Settings.PREF_AUTOSPACE_AFTER_GESTURE_TYPING to PrefValueType.BOOLEAN,
        Settings.PREF_AUTOSPACE_BEFORE_GESTURE_TYPING to PrefValueType.BOOLEAN,
        Settings.PREF_SHIFT_REMOVES_AUTOSPACE to PrefValueType.BOOLEAN,
        Settings.PREF_ALWAYS_INCOGNITO_MODE to PrefValueType.BOOLEAN,
        Settings.PREF_GESTURE_INPUT to PrefValueType.BOOLEAN,
        Settings.PREF_GESTURE_PREVIEW_TRAIL to PrefValueType.BOOLEAN,
        Settings.PREF_GESTURE_FLOATING_PREVIEW_TEXT to PrefValueType.BOOLEAN,
        Settings.PREF_GESTURE_FLOATING_PREVIEW_DYNAMIC to PrefValueType.BOOLEAN,
        Settings.PREF_GESTURE_DYNAMIC_PREVIEW_FOLLOW_SYSTEM to PrefValueType.BOOLEAN,
        Settings.PREF_GESTURE_SPACE_AWARE to PrefValueType.BOOLEAN,
        Settings.PREF_GESTURE_FAST_TYPING_COOLDOWN to PrefValueType.INT,
        Settings.PREF_GESTURE_TRAIL_FADEOUT_DURATION to PrefValueType.INT,
        Settings.PREF_SHOW_SETUP_WIZARD_ICON to PrefValueType.BOOLEAN,
        Settings.PREFS_LONG_PRESS_SYMBOLS_FOR_NUMPAD to PrefValueType.BOOLEAN,
        Settings.PREF_ENABLE_CLIPBOARD_HISTORY to PrefValueType.BOOLEAN,
        Settings.PREF_CLIPBOARD_HISTORY_RETENTION_TIME to PrefValueType.INT,
        Settings.PREF_CLIPBOARD_HISTORY_PINNED_FIRST to PrefValueType.BOOLEAN,
        Settings.PREF_CLIPBOARD_USE_FILES to PrefValueType.BOOLEAN,
        Settings.PREF_CLIPBOARD_FILES_SIZE_LIMIT to PrefValueType.INT,
        Settings.PREF_ABC_AFTER_EMOJI to PrefValueType.BOOLEAN,
        Settings.PREF_ABC_AFTER_CLIP to PrefValueType.BOOLEAN,
        Settings.PREF_ABC_AFTER_SYMBOL_SPACE to PrefValueType.BOOLEAN,
        Settings.PREF_ABC_AFTER_NUMPAD_SPACE to PrefValueType.BOOLEAN,
        Settings.PREF_TIMESTAMP_FORMAT to PrefValueType.STRING,
        Settings.PREF_VERSION_CODE to PrefValueType.INT,

        // Debug settings
        DebugSettings.PREF_DEBUG_MODE to PrefValueType.BOOLEAN,
        DebugSettings.PREF_FORCE_NON_DISTINCT_MULTITOUCH to PrefValueType.BOOLEAN,
        DebugSettings.PREF_SLIDING_KEY_INPUT_PREVIEW to PrefValueType.BOOLEAN,
        DebugSettings.PREF_SHOW_DEBUG_SETTINGS to PrefValueType.BOOLEAN,
        DebugSettings.PREF_SHOW_SUGGESTION_INFOS to PrefValueType.BOOLEAN,

        // Gesture data gathering prefs
        "gesture_data_word_exclusions" to PrefValueType.STRING,
        "gesture_data_app_exclusions" to PrefValueType.STRING,
        "gesture_data_app_exclusions_ignore_by_default" to PrefValueType.BOOLEAN,
        "gesture_data_deleted_active_words" to PrefValueType.INT,
        "gesture_data_deleted_background_words" to PrefValueType.INT,
        "gesture_data_background_notify_count" to PrefValueType.INT,
        "gesture_data_background_gathering_enabled" to PrefValueType.BOOLEAN,
        "gesture_data_background_gathering_manual_save" to PrefValueType.BOOLEAN,
        "gesture_data_background_gathering_disabled_before" to PrefValueType.LONG,
        "gesture_data_end_notification_shown" to PrefValueType.BOOLEAN,
        "gesture_data_show_promotion_dialog_next_time" to PrefValueType.LONG,
        "gesture_data_show_reminder_dialog_next_time" to PrefValueType.LONG,
    )

    private val prefixTypes: List<Pair<String, PrefValueType>> = listOf(
        Settings.PREF_USER_COLORS_PREFIX to PrefValueType.STRING,
        Settings.PREF_USER_ALL_COLORS_PREFIX to PrefValueType.STRING,
        Settings.PREF_USER_MORE_COLORS_PREFIX to PrefValueType.INT,
        Settings.PREF_LAYOUT_PREFIX to PrefValueType.STRING,
        Settings.PREF_SAVED_APP_SUBTYPE_PREFIX to PrefValueType.STRING,
        Settings.PREF_ONE_HANDED_MODE_PREFIX to PrefValueType.BOOLEAN,
        Settings.PREF_ONE_HANDED_GRAVITY_PREFIX to PrefValueType.INT,
        Settings.PREF_ONE_HANDED_SCALE_PREFIX to PrefValueType.FLOAT,
        Settings.PREF_SPLIT_SPACER_SCALE_PREFIX to PrefValueType.FLOAT,
        Settings.PREF_KEYBOARD_HEIGHT_SCALE_PREFIX to PrefValueType.FLOAT,
        Settings.PREF_BOTTOM_ROW_SCALE_PREFIX to PrefValueType.FLOAT,
        Settings.PREF_BOTTOM_PADDING_SCALE_PREFIX to PrefValueType.FLOAT,
        Settings.PREF_SIDE_PADDING_SCALE_PREFIX to PrefValueType.FLOAT,
        Settings.PREF_KEY_GAP_SCALE_PREFIX to PrefValueType.FLOAT,
        Settings.PREF_FLOATING_HEIGHT_PREFIX to PrefValueType.INT,
        Settings.PREF_FLOATING_WIDTH_PREFIX to PrefValueType.INT,
        Settings.PREF_FLOATING_ENABLED_PREFIX to PrefValueType.BOOLEAN,
        Settings.PREF_FLOATING_POS_X_PREFIX to PrefValueType.INT,
        Settings.PREF_FLOATING_POS_Y_PREFIX to PrefValueType.INT,
        DebugSettings.PREF_KEY_DUMP_DICT_PREFIX to PrefValueType.BOOLEAN,
    )

    fun expectedTypeFor(key: String): PrefValueType? {
        exactTypes[key]?.let { return it }
        return prefixTypes.firstOrNull { key.startsWith(it.first) }?.second
    }

    fun toTypedPrefValue(value: Any?): TypedPrefValue? = when (value) {
        is Boolean -> TypedPrefValue(type = PrefValueType.BOOLEAN.name, booleanValue = value)
        is Int -> TypedPrefValue(type = PrefValueType.INT.name, intValue = value)
        is Long -> TypedPrefValue(type = PrefValueType.LONG.name, longValue = value)
        is Float -> if (value.isFinite()) TypedPrefValue(type = PrefValueType.FLOAT.name, floatValue = value) else null
        is String -> TypedPrefValue(type = PrefValueType.STRING.name, stringValue = value)
        is Set<*> -> TypedPrefValue(
            type = PrefValueType.STRING_SET.name,
            stringSetValue = value.filterIsInstance<String>().toSet(),
        )
        else -> null
    }

    fun fromPreferencesMap(all: Map<String?, Any?>): Map<String, TypedPrefValue> {
        val result = sortedMapOf<String, TypedPrefValue>()
        for ((key, value) in all) {
            if (key == null || key in EXCLUDED_KEYS) continue
            toTypedPrefValue(value)?.let { result[key] = it }
        }
        return result
    }

    fun resolveValue(key: String, entry: TypedPrefValue): ResolvedPref {
        if (key in EXCLUDED_KEYS) return ResolvedPref.Skipped
        val entryType = PrefValueType.entries.firstOrNull { it.name == entry.type } ?: return ResolvedPref.Skipped
        val rawValue: Any = when (entryType) {
            PrefValueType.BOOLEAN -> entry.booleanValue
            PrefValueType.INT -> entry.intValue
            PrefValueType.LONG -> entry.longValue
            PrefValueType.FLOAT -> entry.floatValue?.takeIf { it.isFinite() }
            PrefValueType.STRING -> entry.stringValue
            PrefValueType.STRING_SET -> entry.stringSetValue
        } ?: return ResolvedPref.Skipped

        val expected = expectedTypeFor(key)
        val resolved = when {
            expected == null -> ResolvedPref.Exact(entryType, rawValue)
            expected == entryType -> ResolvedPref.Exact(expected, rawValue)
            entryType == PrefValueType.INT && expected == PrefValueType.FLOAT ->
                ResolvedPref.Coerced(PrefValueType.FLOAT, (rawValue as Int).toFloat())
            entryType == PrefValueType.INT && expected == PrefValueType.LONG ->
                ResolvedPref.Coerced(PrefValueType.LONG, (rawValue as Int).toLong())
            entryType == PrefValueType.LONG && expected == PrefValueType.FLOAT ->
                ResolvedPref.Coerced(PrefValueType.FLOAT, (rawValue as Long).toFloat())
            entryType == PrefValueType.FLOAT && expected == PrefValueType.INT -> {
                val f = rawValue as Float
                val asInt = f.toInt()
                if (f.isFinite() && asInt.toFloat() == f) ResolvedPref.Coerced(PrefValueType.INT, asInt)
                else return ResolvedPref.Skipped
            }
            entryType == PrefValueType.LONG && expected == PrefValueType.INT -> {
                val l = rawValue as Long
                if (l in Int.MIN_VALUE..Int.MAX_VALUE) ResolvedPref.Coerced(PrefValueType.INT, l.toInt())
                else return ResolvedPref.Skipped
            }
            else -> return ResolvedPref.Skipped
        }

        val resolvedType = when (resolved) {
            is ResolvedPref.Exact -> resolved.valueType
            is ResolvedPref.Coerced -> resolved.valueType
            ResolvedPref.Skipped -> return ResolvedPref.Skipped
        }
        val resolvedVal = when (resolved) {
            is ResolvedPref.Exact -> resolved.value
            is ResolvedPref.Coerced -> resolved.value
            ResolvedPref.Skipped -> return ResolvedPref.Skipped
        }

        if (!isValidDomainValue(key, resolvedType, resolvedVal)) {
            return ResolvedPref.Skipped
        }
        return resolved
    }

    private fun isValidDomainValue(key: String, type: PrefValueType, value: Any): Boolean {
        return when (key) {
            Settings.PREF_TOOLBAR_MODE ->
                type == PrefValueType.STRING && value in ToolbarMode.entries.map { it.name }
            Settings.PREF_SPACE_HORIZONTAL_SWIPE, Settings.PREF_SPACE_VERTICAL_SWIPE ->
                type == PrefValueType.STRING && value in KeyboardActionListener.SwipeAction.entries.map { it.name }
            Settings.PREF_BRAHMIC_INPUT_MODE ->
                type == PrefValueType.INT && (value as Int) in BrahmicInputMode.entries.indices
            else -> true
        }
    }

    @SuppressLint("ApplySharedPref")
    fun applyPreferences(
        source: Map<String, TypedPrefValue>,
        target: SharedPreferences,
        isMainPrefs: Boolean,
        sourceAppVersionCode: Int,
        currentAppVersionCode: Int,
    ): PrefApplyStats {
        val preservedExcluded = target.all.filterKeys { it in EXCLUDED_KEYS }
        val editor = target.edit()
        editor.clear()

        var applied = 0
        var coerced = 0
        var skipped = 0

        for ((key, entry) in source) {
            when (val resolved = resolveValue(key, entry)) {
                is ResolvedPref.Exact -> {
                    val value = if (isMainPrefs) sanitizeMainPrefValue(key, resolved.value) else resolved.value
                    putPref(editor, key, resolved.valueType, value)
                    applied++
                }
                is ResolvedPref.Coerced -> {
                    val value = if (isMainPrefs) sanitizeMainPrefValue(key, resolved.value) else resolved.value
                    putPref(editor, key, resolved.valueType, value)
                    coerced++
                }
                ResolvedPref.Skipped -> skipped++
            }
        }

        for ((key, value) in preservedExcluded) {
            putRawPref(editor, key, value)
        }
        if (isMainPrefs) {
            val stampedVersion = if (sourceAppVersionCode in 1 until currentAppVersionCode) {
                sourceAppVersionCode
            } else {
                currentAppVersionCode
            }
            editor.putInt(Settings.PREF_VERSION_CODE, stampedVersion)
        }
        editor.commit()
        return PrefApplyStats(applied = applied, coerced = coerced, skipped = skipped)
    }

    private fun sanitizeMainPrefValue(key: String, value: Any): Any = when (key) {
        Settings.PREF_TOOLBAR_KEYS -> upgradeToolbarPrefString(value as String, defaultToolbarPref)
        Settings.PREF_PINNED_TOOLBAR_KEYS -> upgradeToolbarPrefString(value as String, defaultPinnedToolbarPref)
        Settings.PREF_CLIPBOARD_TOOLBAR_KEYS -> upgradeToolbarPrefString(value as String, defaultClipboardToolbarPref)
        else -> value
    }

    @Suppress("UNCHECKED_CAST")
    private fun putPref(editor: SharedPreferences.Editor, key: String, type: PrefValueType, value: Any) {
        when (type) {
            PrefValueType.BOOLEAN -> editor.putBoolean(key, value as Boolean)
            PrefValueType.INT -> editor.putInt(key, value as Int)
            PrefValueType.LONG -> editor.putLong(key, value as Long)
            PrefValueType.FLOAT -> editor.putFloat(key, value as Float)
            PrefValueType.STRING -> editor.putString(key, value as String)
            PrefValueType.STRING_SET -> editor.putStringSet(key, value as Set<String>)
        }
    }

    private fun putRawPref(editor: SharedPreferences.Editor, key: String, value: Any?) {
        when (value) {
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
    }
}
