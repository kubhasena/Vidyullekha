// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.keyboard.internal.keyboard_parser

import android.content.Context
import vidyullekha.keyboard.keyboard.internal.KeyboardParams
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.AbstractKeyData
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.AutoTextKeyData
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.CaseSelector
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.CharWidthSelector
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.KanaSelector
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.KeyData
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.KeyboardStateSelector
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.LayoutDirectionSelector
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.MultiTextKeyData
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.ShiftStateSelector
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.TextKeyData
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.VariationSelector
import vidyullekha.keyboard.keyboard.internal.keyboard_parser.floris.toTextKey
import vidyullekha.keyboard.latin.common.splitOnWhitespace
import vidyullekha.keyboard.latin.settings.Settings
import vidyullekha.keyboard.latin.utils.LayoutType
import vidyullekha.keyboard.latin.utils.LayoutUtils
import vidyullekha.keyboard.latin.utils.LayoutUtilsCustom
import vidyullekha.keyboard.latin.utils.Log
import vidyullekha.keyboard.latin.utils.prefs
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic

object LayoutParser {
    private const val TAG = "LayoutParser"
    private val layoutCache = hashMapOf<String, (KeyboardParams) -> MutableList<MutableList<KeyData>>>()
    private val brahmicVowelSlotCache = hashMapOf<String, Map<Int, Int>>()

    fun clearCache() {
        layoutCache.clear()
        brahmicVowelSlotCache.clear()
    }

    /**
     *  Brahmic vowels of the main layout with the easiest slot each of them sits in, see
     *  [BrahmicVowelKeys]. Parses the layout a second time because the scan needs the selector
     *  branches of all shift states, which [parseLayout] has already resolved away.
     */
    fun brahmicVowelSlots(params: KeyboardParams, context: Context): Map<Int, Int> {
        val layoutName = params.mId.subtype.mainLayoutName
        return brahmicVowelSlotCache.getOrPut(layoutName + params.mId.locale.toLanguageTag()) {
            val rows = parseRawLayout(LayoutType.MAIN, layoutName, context).toMutableList()
            if (layoutName.endsWith("+")) // extra keys are part of the layout for these
                for (i in 1..rows.size) params.mLocaleKeyboardInfos.getExtraKeys(i)?.let { rows.add(it) }
            BrahmicVowelKeys.scanSlots(
                rows,
                { params.mLocaleKeyboardInfos.getPopupKeys(it) },
                { params.mLocaleKeyboardInfos.getPriorityPopupKeys(it) },
            )
        }
    }

    private fun parseRawLayout(layoutType: LayoutType, layoutName: String, context: Context): List<List<AbstractKeyData>> {
        val content = getLayoutFileContent(layoutType, layoutName.substringBefore("+"), context).trimStart()
        if (content.startsWith("[") || (LayoutUtilsCustom.isCustomLayout(layoutName) && content.startsWith("//"))) {
            try {
                return parseJsonString(content, false)
            } catch (e: Exception) {
                Log.w(TAG, "could not parse json layout for $layoutName", e)
            }
        }
        return parseSimpleString(content)
    }

    /**
     * Alphabet letter/number rows for IME height: main layout rows, plus the number row when it
     * will be prepended. Excludes the functional spacebar row.
     */
    @JvmStatic
    fun alphabetContentRowCount(context: Context, layoutName: String, showsNumberRow: Boolean): Int {
        val rows = try {
            parseRawLayout(LayoutType.MAIN, layoutName, context).size
        } catch (e: Exception) {
            Log.w(TAG, "could not count rows for $layoutName", e)
            KeyboardParams.DEFAULT_KEYBOARD_ROWS - 1
        }
        return if (showsNumberRow) rows + 1 else rows
    }

    fun parseLayout(layoutType: LayoutType, params: KeyboardParams, context: Context): MutableList<MutableList<KeyData>> {
        if (layoutType == LayoutType.FUNCTIONAL && !params.mId.element.takesFunctionalKeys)
            return mutableListOf(mutableListOf()) // no functional keys
        val layoutName = if (layoutType == LayoutType.MAIN) params.mId.subtype.mainLayoutName
            else params.mId.subtype.layouts[layoutType] ?: Settings.readDefaultLayoutName(layoutType, context.prefs())
        return layoutCache.getOrPut(layoutType.name + layoutName) {
            createCacheLambda(layoutType, layoutName, context)
        }(params).apply {
            // popup symbols and numberLabels are changed in KeyboardParser, but should be clean initially
            // todo: actually the symbols / numberLabels should be handled in a better way that doesn't change the popupSet
            forEach { row -> row.forEach { it.popup.symbol = null; it.popup.numberLabel = null } }
        }
    }

    /**
     *  Parse for json layout files as used in FlorisBoard, see floris directory for classes taken from FlorisBoard.
     *  Some differences to the FlorisBoard keys:
     *   (currently) only normal keys supported
     *   if label or code are missing one is created from the other
     *   auto_text_key ignored (i.e. interpreted like the default TextKey)
     *   codes of multi_text_key not used, only the label
     *   (currently) popups is always read to [number, main, relevant] layoutPopupKeys, no choice of which to use or which hint is provided
     */
    fun parseJsonString(layoutText: String, strict: Boolean = true): List<List<AbstractKeyData>> =
        if (strict) checkJsonConfig.decodeFromString(layoutText.stripCommentLines())
        else florisJsonConfig.decodeFromString(layoutText.stripCommentLines())

    /** Parse simple layouts, defined only as rows of (normal) keys with popup keys. */
    fun parseSimpleString(layoutText: String): List<List<KeyData>> {
        return LayoutUtils.getSimpleRowStrings(layoutText).map { row ->
            row.split("\n").mapNotNull { parseKey(it) }
        }
    }

    private fun parseKey(key: String): KeyData? {
        if (key.isBlank()) return null
        val split = key.splitOnWhitespace()
        return if (split.size == 1) split.first().toTextKey()
        else split.first().toTextKey(split.drop(1))
    }

    private fun createCacheLambda(layoutType: LayoutType, layoutName: String, context: Context):
                (KeyboardParams) -> MutableList<MutableList<KeyData>> {
        val layoutFileContent = getLayoutFileContent(layoutType, layoutName.substringBefore("+"), context).trimStart()
        if (layoutFileContent.startsWith("[") || (LayoutUtilsCustom.isCustomLayout(layoutName) && layoutFileContent.startsWith("//"))) {
            try {
                val florisKeyData = parseJsonString(layoutFileContent, false)
                return { params ->
                    florisKeyData.mapTo(mutableListOf()) { row ->
                        row.mapNotNullTo(mutableListOf()) { it.compute(params) }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "could not parse json layout for $layoutName, falling back to simple layout parsing", e)
            }
        }
        // not a json, or invalid json
        val simpleKeyData = parseSimpleString(layoutFileContent)
        return { params ->
            simpleKeyData.mapIndexedTo(mutableListOf()) { i, row ->
                val newRow = row.toMutableList()
                if (params.mId.element.isAlphabet && layoutName.endsWith("+"))
                    params.mLocaleKeyboardInfos.getExtraKeys(i+1)?.let { newRow.addAll(it) }
                newRow
            }
        }
    }

    private fun getLayoutFileContent(layoutType: LayoutType, layoutName: String, context: Context): String {
        if (LayoutUtilsCustom.isCustomLayout(layoutName))
            LayoutUtilsCustom.getLayoutFiles(layoutType, context)
                .firstOrNull { it.name.startsWith(layoutName) }?.let { return it.readText() }
        return LayoutUtils.getContent(layoutType, layoutName, context)
    }

    // allow commenting lines by starting them with "//"
    private fun String.stripCommentLines(): String =
        split("\n").filterNot { it.startsWith("//") }.joinToString("\n")

    /*
     * Copyright (C) 2021 Patrick Goldinger
     * modified
     * SPDX-License-Identifier: Apache-2.0
     */
    @OptIn(ExperimentalSerializationApi::class)
    private val florisJsonConfig = Json {
        allowTrailingComma = true
        classDiscriminator = "$"
        encodeDefaults = true
        ignoreUnknownKeys = true
        isLenient = true
        serializersModule = SerializersModule {
            polymorphic(AbstractKeyData::class) {
                subclass(TextKeyData::class, TextKeyData.serializer())
                subclass(AutoTextKeyData::class, AutoTextKeyData.serializer())
                subclass(MultiTextKeyData::class, MultiTextKeyData.serializer())
                subclass(CaseSelector::class, CaseSelector.serializer())
                subclass(ShiftStateSelector::class, ShiftStateSelector.serializer())
                subclass(VariationSelector::class, VariationSelector.serializer())
                subclass(KeyboardStateSelector::class, KeyboardStateSelector.serializer())
                subclass(LayoutDirectionSelector::class, LayoutDirectionSelector.serializer())
                subclass(CharWidthSelector::class, CharWidthSelector.serializer())
                subclass(KanaSelector::class, KanaSelector.serializer())
                defaultDeserializer { TextKeyData.serializer() }
            }
            polymorphic(KeyData::class) {
                subclass(TextKeyData::class, TextKeyData.serializer())
                subclass(AutoTextKeyData::class, AutoTextKeyData.serializer())
                subclass(MultiTextKeyData::class, MultiTextKeyData.serializer())
                defaultDeserializer { TextKeyData.serializer() }
            }
        }
    }

    // copy of florisJsonConfig, but with ignoreUnknownKeys = false so users get warned
    // this is not default because users may have old layouts that should not stop working on app upgrade
    @OptIn(ExperimentalSerializationApi::class)
    private val checkJsonConfig = Json {
        allowTrailingComma = true
        classDiscriminator = "$"
        encodeDefaults = true
        ignoreUnknownKeys = false
        isLenient = true
        serializersModule = SerializersModule {
            polymorphic(AbstractKeyData::class) {
                subclass(TextKeyData::class, TextKeyData.serializer())
                subclass(AutoTextKeyData::class, AutoTextKeyData.serializer())
                subclass(MultiTextKeyData::class, MultiTextKeyData.serializer())
                subclass(CaseSelector::class, CaseSelector.serializer())
                subclass(ShiftStateSelector::class, ShiftStateSelector.serializer())
                subclass(VariationSelector::class, VariationSelector.serializer())
                subclass(KeyboardStateSelector::class, KeyboardStateSelector.serializer())
                subclass(LayoutDirectionSelector::class, LayoutDirectionSelector.serializer())
                subclass(CharWidthSelector::class, CharWidthSelector.serializer())
                subclass(KanaSelector::class, KanaSelector.serializer())
                defaultDeserializer { TextKeyData.serializer() }
            }
            polymorphic(KeyData::class) {
                subclass(TextKeyData::class, TextKeyData.serializer())
                subclass(AutoTextKeyData::class, AutoTextKeyData.serializer())
                subclass(MultiTextKeyData::class, MultiTextKeyData.serializer())
                defaultDeserializer { TextKeyData.serializer() }
            }
        }
    }
}
