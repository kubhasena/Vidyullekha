// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.latin.backup

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import vidyullekha.keyboard.ShadowInputMethodManager2
import vidyullekha.keyboard.latin.BuildConfig
import vidyullekha.keyboard.latin.checkVersionUpgrade
import vidyullekha.keyboard.latin.common.Constants.Separators
import vidyullekha.keyboard.latin.database.ClipboardDao
import vidyullekha.keyboard.latin.settings.Defaults
import vidyullekha.keyboard.latin.settings.Settings
import vidyullekha.keyboard.latin.utils.DeviceProtectedUtils
import vidyullekha.keyboard.latin.utils.LayoutType
import vidyullekha.keyboard.latin.utils.LayoutType.Companion.folder
import vidyullekha.keyboard.latin.utils.ToolbarKey
import vidyullekha.keyboard.latin.utils.defaultToolbarPref
import vidyullekha.keyboard.latin.utils.prefs
import vidyullekha.keyboard.latin.utils.protectedPrefs
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(shadows = [ShadowInputMethodManager2::class])
class BackupManagerTest {
    private lateinit var context: Context
    private lateinit var filesDir: File
    private lateinit var protectedFilesDir: File

    @BeforeTest
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Settings.getInstance().loadSettings(context)
        filesDir = context.filesDir!!
        protectedFilesDir = DeviceProtectedUtils.getFilesDir(context)

        context.prefs().edit(commit = true) { clear() }
        context.protectedPrefs().edit(commit = true) { clear() }

        File(protectedFilesDir, "layouts").deleteRecursively()
        protectedFilesDir.listFiles()?.forEach {
            if (it.isFile && (it.name.startsWith("custom_font") || it.name.startsWith("custom_emoji_font") || it.name.startsWith("custom_background_image"))) {
                it.delete()
            }
        }
        File(filesDir, "dicts").deleteRecursively()
        File(filesDir, "blacklists").deleteRecursively()
        filesDir.listFiles()?.forEach {
            if (it.isDirectory && it.name.startsWith("UserHistoryDictionary")) {
                it.deleteRecursively()
            }
        }
        File(filesDir, "clipboard").deleteRecursively()
        ClipboardDao.getInstance(context)?.clear()
    }

    @AfterTest
    fun tearDown() {
        context.prefs().edit(commit = true) { clear() }
        context.protectedPrefs().edit(commit = true) { clear() }
    }

    @Test
    fun fullRoundTripRestoresAllCategories() {
        val prefs = context.prefs()
        val protectedPrefs = context.protectedPrefs()
        prefs.edit(commit = true) {
            putInt(Settings.PREF_BRAHMIC_INPUT_MODE, 2)
            putBoolean(Settings.PREF_BRAHMIC_VOWEL_LABELS, true)
            putFloat(Settings.PREF_FONT_SCALE, 1.25f)
            putString(Settings.PREF_THEME_COLORS, "my_custom_theme")
            putString("${Settings.PREF_USER_COLORS_PREFIX}my_custom_theme", "[{\"name\":\"background\",\"auto\":false,\"color\":-1}]")
        }
        protectedPrefs.edit(commit = true) {
            putBoolean("custom_protected_flag", true)
        }

        val layoutFile = File(protectedFilesDir, "${LayoutType.MAIN.folder}/custom.sa.test.")
        layoutFile.parentFile?.mkdirs()
        layoutFile.writeText("[ [ { \"label\": \"अ\" } ] ]")

        val customFont = Settings.getCustomFontFile(context)
        customFont.writeBytes(byteArrayOf(1, 2, 3, 4))
        val customBg = Settings.getCustomBackgroundFile(context, false, false)
        customBg.writeBytes(byteArrayOf(5, 6, 7))

        val userDict = File(filesDir, "dicts/sa/1_user.dict")
        userDict.parentFile?.mkdirs()
        userDict.writeBytes(byteArrayOf(9, 10, 11))
        val blacklist = File(filesDir, "blacklists/en.txt")
        blacklist.parentFile?.mkdirs()
        blacklist.writeText("badword\n")
        val historyFile = File(filesDir, "UserHistoryDictionary.sa/UserHistoryDictionary.sa.body")
        historyFile.parentFile?.mkdirs()
        historyFile.writeBytes(byteArrayOf(12, 13))

        val clipDir = File(filesDir, "clipboard")
        clipDir.mkdirs()
        File(clipDir, "clip_img.png").writeBytes(byteArrayOf(21, 22, 23))
        val dao = ClipboardDao.getInstance(context)!!
        dao.insertNewEntry(1000L, true, "नमस्ते", null, null, null)
        dao.insertNewEntry(2000L, false, "image", "clip_img.png", listOf("image/png"), null)

        val clipBackupEntries = dao.getAll().map {
            ClipboardBackupEntry(it.timeStamp, it.isPinned, it.text, it.filename, it.mimeTypes)
        }

        val out = ByteArrayOutputStream()
        val manifest = BackupManager.exportToStream(
            output = out,
            categories = BackupCategory.entries.toSet(),
            prefsMap = prefs.all,
            protectedPrefsMap = protectedPrefs.all,
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            clipboardEntries = clipBackupEntries,
        )
        assertEquals(BACKUP_FORMAT_VERSION, manifest.formatVersion)

        // Wipe everything locally
        setUp()
        assertFalse(layoutFile.exists())
        assertFalse(customFont.exists())
        assertFalse(userDict.exists())
        assertEquals(0, dao.count())

        val bytes = out.toByteArray()
        val inspection = BackupManager.inspectStream(ByteArrayInputStream(bytes), BuildConfig.VERSION_CODE)
        assertEquals(BackupCategory.entries.toSet(), inspection.availableCategories)

        val result = BackupManager.restoreFromStream(
            input = ByteArrayInputStream(bytes),
            selectedCategories = BackupCategory.entries.toSet(),
            prefs = prefs,
            protectedPrefs = protectedPrefs,
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            cacheDir = context.cacheDir,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
            clipboardRestoreHandler = { entries ->
                dao.clear()
                entries.forEach { e ->
                    dao.insertNewEntry(e.timestamp, e.pinned, e.text, e.filename, e.mimeTypes, null)
                }
            },
        )
        BackupManager.applyPostRestoreReloads(context, result.restoredCategories)

        assertEquals(2, prefs.getInt(Settings.PREF_BRAHMIC_INPUT_MODE, 0))
        assertTrue(prefs.getBoolean(Settings.PREF_BRAHMIC_VOWEL_LABELS, false))
        assertEquals(1.25f, prefs.getFloat(Settings.PREF_FONT_SCALE, 1f))
        assertEquals("my_custom_theme", prefs.getString(Settings.PREF_THEME_COLORS, ""))
        assertTrue(protectedPrefs.getBoolean("custom_protected_flag", false))

        assertTrue(layoutFile.isFile)
        assertEquals("[ [ { \"label\": \"अ\" } ] ]", layoutFile.readText())
        assertTrue(customFont.isFile)
        assertEquals(listOf<Byte>(1, 2, 3, 4), customFont.readBytes().toList())
        assertTrue(customBg.isFile)
        assertEquals(listOf<Byte>(5, 6, 7), customBg.readBytes().toList())
        assertTrue(userDict.isFile)
        assertEquals("badword\n", blacklist.readText())
        assertTrue(historyFile.isFile)
        assertTrue(File(clipDir, "clip_img.png").isFile)
        assertEquals(2, dao.count())
        assertEquals(setOf("नमस्ते", "image"), dao.getAll().mapNotNull { it.text }.toSet())
    }

    @Test
    fun olderBackupMissingNewSettingsUsesDefaultsAndTriggersUpgrade() {
        val oldPrefs = mapOf(
            Settings.PREF_AUTO_CAP to TypedPrefValue(PrefValueType.BOOLEAN.name, booleanValue = false),
            Settings.PREF_PINNED_TOOLBAR_KEYS to TypedPrefValue(PrefValueType.STRING.name, stringValue = "SETTINGS${Separators.KV}true"),
        )
        val zipBytes = createCustomBackupZip(
            manifest = BackupManifest(
                formatVersion = 1,
                appVersionCode = 3900,
                appVersionName = "3.9",
                packageName = "vidyullekha.keyboard",
                createdAtMillis = 12345L,
                categories = setOf(BackupCategory.SETTINGS.name),
            ),
            settingsPayload = BackupPreferences(prefs = oldPrefs),
        )

        val prefs = context.prefs()
        val result = BackupManager.restoreFromStream(
            input = ByteArrayInputStream(zipBytes),
            selectedCategories = setOf(BackupCategory.SETTINGS),
            prefs = prefs,
            protectedPrefs = context.protectedPrefs(),
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            cacheDir = context.cacheDir,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
        )

        assertEquals(3900, prefs.getInt(Settings.PREF_VERSION_CODE, 0))
        assertFalse(prefs.getBoolean(Settings.PREF_AUTO_CAP, Defaults.PREF_AUTO_CAP))
        // Missing newer setting falls back cleanly to default
        assertEquals(Defaults.PREF_BRAHMIC_INPUT_MODE, prefs.getInt(Settings.PREF_BRAHMIC_INPUT_MODE, Defaults.PREF_BRAHMIC_INPUT_MODE))
        // Upgrade runs on post-restore reload
        checkVersionUpgrade(context)
        assertEquals(BuildConfig.VERSION_CODE, prefs.getInt(Settings.PREF_VERSION_CODE, 0))
        assertEquals(0, result.skippedPrefs)
    }

    @Test
    fun newerBackupWithExtraFieldsAndUnknownEnumsRestoresSafely() {
        val futureToolbar = "$defaultToolbarPref${Separators.ENTRY}FUTURE_TOOLBAR_KEY${Separators.KV}true"
        val newerManifestJson = """
            {
              "formatVersion": 99,
              "appVersionCode": 999999,
              "appVersionName": "99.0",
              "packageName": "vidyullekha.keyboard",
              "createdAtMillis": 1700000000000,
              "categories": ["SETTINGS", "FUTURE_CAT"],
              "unknownFutureField": "ignored"
            }
        """.trimIndent()
        val settingsPayload = BackupPreferences(
            prefs = mapOf(
                Settings.PREF_AUTO_CAP to TypedPrefValue(PrefValueType.BOOLEAN.name, booleanValue = false),
                Settings.PREF_TOOLBAR_MODE to TypedPrefValue(PrefValueType.STRING.name, stringValue = "FUTURE_TOOLBAR_MODE"),
                Settings.PREF_SPACE_HORIZONTAL_SWIPE to TypedPrefValue(PrefValueType.STRING.name, stringValue = "FUTURE_SWIPE"),
                Settings.PREF_TOOLBAR_KEYS to TypedPrefValue(PrefValueType.STRING.name, stringValue = futureToolbar),
                Settings.PREF_BRAHMIC_INPUT_MODE to TypedPrefValue(PrefValueType.INT.name, intValue = 99),
                "future_toggle" to TypedPrefValue(PrefValueType.BOOLEAN.name, booleanValue = true),
            ),
        )
        val zipBytes = createCustomBackupZip(
            rawManifestJson = newerManifestJson,
            settingsPayload = settingsPayload,
        )

        val inspection = BackupManager.inspectStream(ByteArrayInputStream(zipBytes), BuildConfig.VERSION_CODE)
        assertTrue(inspection.isFromNewerApp)
        assertTrue(inspection.isFromNewerFormat)
        assertEquals(setOf(BackupCategory.SETTINGS), inspection.availableCategories)

        val prefs = context.prefs()
        BackupManager.restoreFromStream(
            input = ByteArrayInputStream(zipBytes),
            selectedCategories = setOf(BackupCategory.SETTINGS),
            prefs = prefs,
            protectedPrefs = context.protectedPrefs(),
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            cacheDir = context.cacheDir,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
        )

        assertFalse(prefs.getBoolean(Settings.PREF_AUTO_CAP, Defaults.PREF_AUTO_CAP))
        assertEquals(BuildConfig.VERSION_CODE, prefs.getInt(Settings.PREF_VERSION_CODE, 0))
        // Invalid enum values were sanitized away
        assertFalse(prefs.contains(Settings.PREF_TOOLBAR_MODE))
        assertFalse(prefs.contains(Settings.PREF_SPACE_HORIZONTAL_SWIPE))
        assertFalse(prefs.contains(Settings.PREF_BRAHMIC_INPUT_MODE))
        // Unknown ToolbarKey was stripped
        val restoredToolbar = prefs.getString(Settings.PREF_TOOLBAR_KEYS, "")!!
        assertFalse("FUTURE_TOOLBAR_KEY" in restoredToolbar)
        assertTrue(ToolbarKey.SETTINGS.name in restoredToolbar)
    }

    @Test
    fun typeMismatchCoercionAndSkippingPreventsClassCastException() {
        assertNull(BackupPrefSchema.toTypedPrefValue(Float.NaN))
        assertEquals(
            ResolvedPref.Skipped,
            BackupPrefSchema.resolveValue(
                Settings.PREF_SPACEBAR_HEIGHT_SCALE,
                TypedPrefValue(PrefValueType.FLOAT.name, floatValue = Float.NaN),
            ),
        )

        val settingsPayload = BackupPreferences(
            prefs = mapOf(
                // Int where Float is expected -> coerced safely to Float
                Settings.PREF_FONT_SCALE to TypedPrefValue(PrefValueType.INT.name, intValue = 2),
                // String where Boolean is expected -> skipped safely
                Settings.PREF_AUTO_CAP to TypedPrefValue(PrefValueType.STRING.name, stringValue = "not_a_boolean"),
                // Missing typed payload -> skipped safely
                Settings.PREF_SPACEBAR_HEIGHT_SCALE to TypedPrefValue(PrefValueType.FLOAT.name, floatValue = null),
            ),
        )
        val zipBytes = createCustomBackupZip(
            manifest = BackupManifest(
                formatVersion = 1,
                appVersionCode = BuildConfig.VERSION_CODE,
                categories = setOf(BackupCategory.SETTINGS.name),
            ),
            settingsPayload = settingsPayload,
        )

        val prefs = context.prefs()
        val result = BackupManager.restoreFromStream(
            input = ByteArrayInputStream(zipBytes),
            selectedCategories = setOf(BackupCategory.SETTINGS),
            prefs = prefs,
            protectedPrefs = context.protectedPrefs(),
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            cacheDir = context.cacheDir,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
        )

        assertEquals(1, result.coercedPrefs)
        assertEquals(2, result.skippedPrefs)
        assertEquals(2.0f, prefs.getFloat(Settings.PREF_FONT_SCALE, 1.0f))
        assertEquals(Defaults.PREF_AUTO_CAP, prefs.getBoolean(Settings.PREF_AUTO_CAP, Defaults.PREF_AUTO_CAP))
        assertEquals(Defaults.PREF_SPACEBAR_HEIGHT_SCALE, prefs.getFloat(Settings.PREF_SPACEBAR_HEIGHT_SCALE, Defaults.PREF_SPACEBAR_HEIGHT_SCALE))
    }

    @Test
    fun selectiveCategoryRestoreLeavesOtherCategoriesUntouched() {
        val prefs = context.prefs()
        prefs.edit(commit = true) { putBoolean(Settings.PREF_AUTO_CAP, false) }
        val liveLayout = File(protectedFilesDir, "${LayoutType.MAIN.folder}/custom.sa.live.")
        liveLayout.parentFile?.mkdirs()
        liveLayout.writeText("live")
        val backupLayout = File(protectedFilesDir, "${LayoutType.MAIN.folder}/custom.sa.backed.")

        // Create backup containing SETTINGS (auto_cap = true) and LAYOUTS (custom.sa.backed.)
        prefs.edit(commit = true) { putBoolean(Settings.PREF_AUTO_CAP, true) }
        liveLayout.delete()
        backupLayout.writeText("backed")

        val out = ByteArrayOutputStream()
        BackupManager.exportToStream(
            output = out,
            categories = setOf(BackupCategory.SETTINGS, BackupCategory.LAYOUTS),
            prefsMap = prefs.all,
            protectedPrefsMap = emptyMap(),
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            clipboardEntries = emptyList(),
        )

        // Restore live state before selective import
        prefs.edit(commit = true) { putBoolean(Settings.PREF_AUTO_CAP, false) }
        backupLayout.delete()
        liveLayout.writeText("live")

        // Restore ONLY LAYOUTS
        BackupManager.restoreFromStream(
            input = ByteArrayInputStream(out.toByteArray()),
            selectedCategories = setOf(BackupCategory.LAYOUTS),
            prefs = prefs,
            protectedPrefs = context.protectedPrefs(),
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            cacheDir = context.cacheDir,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
        )
        assertFalse(prefs.getBoolean(Settings.PREF_AUTO_CAP, true))
        assertFalse(liveLayout.exists())
        assertEquals("backed", backupLayout.readText())

        // Put live layout back, then restore ONLY SETTINGS
        backupLayout.delete()
        liveLayout.writeText("live")
        BackupManager.restoreFromStream(
            input = ByteArrayInputStream(out.toByteArray()),
            selectedCategories = setOf(BackupCategory.SETTINGS),
            prefs = prefs,
            protectedPrefs = context.protectedPrefs(),
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            cacheDir = context.cacheDir,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
        )
        assertTrue(prefs.getBoolean(Settings.PREF_AUTO_CAP, false))
        assertEquals("live", liveLayout.readText())
    }

    @Test
    fun zipSlipEntryIsRejectedWithoutTouchingLiveData() {
        val prefs = context.prefs()
        prefs.edit(commit = true) { putString(Settings.PREF_SPACE_BAR_TEXT, "keep_me") }

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(backupJson.encodeToString(BackupManifest(categories = setOf(BackupCategory.SETTINGS.name))).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("../evil.txt"))
            zip.write("evil".toByteArray())
            zip.closeEntry()
        }

        assertFailsWith<SecurityException> {
            BackupManager.restoreFromStream(
                input = ByteArrayInputStream(out.toByteArray()),
                selectedCategories = setOf(BackupCategory.SETTINGS),
                prefs = prefs,
                protectedPrefs = context.protectedPrefs(),
                filesDir = filesDir,
                protectedFilesDir = protectedFilesDir,
                cacheDir = context.cacheDir,
                currentAppVersionCode = BuildConfig.VERSION_CODE,
            )
        }
        assertEquals("keep_me", prefs.getString(Settings.PREF_SPACE_BAR_TEXT, ""))
    }

    @Test
    fun corruptZipLeavesExistingDataIntact() {
        val prefs = context.prefs()
        prefs.edit(commit = true) { putString(Settings.PREF_SPACE_BAR_TEXT, "untouched") }
        val customLayout = File(protectedFilesDir, "${LayoutType.MAIN.folder}/custom.sa.keep.")
        customLayout.parentFile?.mkdirs()
        customLayout.writeText("keep")

        assertFailsWith<Exception> {
            BackupManager.restoreFromStream(
                input = ByteArrayInputStream("not a valid zip".toByteArray()),
                selectedCategories = BackupCategory.entries.toSet(),
                prefs = prefs,
                protectedPrefs = context.protectedPrefs(),
                filesDir = filesDir,
                protectedFilesDir = protectedFilesDir,
                cacheDir = context.cacheDir,
                currentAppVersionCode = BuildConfig.VERSION_CODE,
            )
        }
        assertEquals("untouched", prefs.getString(Settings.PREF_SPACE_BAR_TEXT, ""))
        assertEquals("keep", customLayout.readText())
    }

    @Test
    fun excludedMachineLocalPrefsAreNotExportedOrOverwritten() {
        val protectedPrefs = context.protectedPrefs()
        protectedPrefs.edit(commit = true) { putString(Settings.PREF_LIBRARY_CHECKSUM, "device_a_checksum") }

        val out = ByteArrayOutputStream()
        BackupManager.exportToStream(
            output = out,
            categories = setOf(BackupCategory.SETTINGS),
            prefsMap = emptyMap(),
            protectedPrefsMap = protectedPrefs.all,
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            clipboardEntries = emptyList(),
        )

        // Device B has its own checksum and restores backup from Device A (or backup with injected checksum)
        protectedPrefs.edit(commit = true) { putString(Settings.PREF_LIBRARY_CHECKSUM, "device_b_checksum") }
        BackupManager.restoreFromStream(
            input = ByteArrayInputStream(out.toByteArray()),
            selectedCategories = setOf(BackupCategory.SETTINGS),
            prefs = context.prefs(),
            protectedPrefs = protectedPrefs,
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            cacheDir = context.cacheDir,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
        )
        assertEquals("device_b_checksum", protectedPrefs.getString(Settings.PREF_LIBRARY_CHECKSUM, ""))

        // Also verify an archive explicitly containing PREF_LIBRARY_CHECKSUM cannot overwrite local checksum
        val forged = createCustomBackupZip(
            manifest = BackupManifest(categories = setOf(BackupCategory.SETTINGS.name)),
            settingsPayload = BackupPreferences(
                protectedPrefs = mapOf(
                    Settings.PREF_LIBRARY_CHECKSUM to TypedPrefValue(PrefValueType.STRING.name, stringValue = "forged"),
                ),
            ),
        )
        val result = BackupManager.restoreFromStream(
            input = ByteArrayInputStream(forged),
            selectedCategories = setOf(BackupCategory.SETTINGS),
            prefs = context.prefs(),
            protectedPrefs = protectedPrefs,
            filesDir = filesDir,
            protectedFilesDir = protectedFilesDir,
            cacheDir = context.cacheDir,
            currentAppVersionCode = BuildConfig.VERSION_CODE,
        )
        assertEquals(1, result.skippedPrefs)
        assertEquals("device_b_checksum", protectedPrefs.getString(Settings.PREF_LIBRARY_CHECKSUM, ""))
    }

    private fun createCustomBackupZip(
        manifest: BackupManifest? = null,
        rawManifestJson: String? = null,
        settingsPayload: BackupPreferences? = null,
        rawSettingsJson: String? = null,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            val manifestText = rawManifestJson ?: backupJson.encodeToString(manifest!!)
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestText.toByteArray())
            zip.closeEntry()
            val settingsText = rawSettingsJson ?: settingsPayload?.let { backupJson.encodeToString(it) }
            if (settingsText != null) {
                zip.putNextEntry(ZipEntry("settings.json"))
                zip.write(settingsText.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
