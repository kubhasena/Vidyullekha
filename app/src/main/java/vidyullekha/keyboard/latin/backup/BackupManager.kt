// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.latin.backup

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import vidyullekha.keyboard.dictionarypack.DictionaryPackConstants
import vidyullekha.keyboard.keyboard.KeyboardSwitcher
import vidyullekha.keyboard.keyboard.KeyboardTypeface
import vidyullekha.keyboard.keyboard.emoji.SupportedEmojis
import vidyullekha.keyboard.latin.BuildConfig
import vidyullekha.keyboard.latin.checkVersionUpgrade
import vidyullekha.keyboard.latin.common.FileUtils
import vidyullekha.keyboard.latin.database.ClipboardDao
import vidyullekha.keyboard.latin.settings.Settings
import vidyullekha.keyboard.latin.utils.DeviceProtectedUtils
import vidyullekha.keyboard.latin.utils.DictionaryInfoUtils
import vidyullekha.keyboard.latin.utils.LayoutUtilsCustom
import vidyullekha.keyboard.latin.utils.Log
import vidyullekha.keyboard.latin.utils.SubtypeSettings
import vidyullekha.keyboard.latin.utils.getActivity
import vidyullekha.keyboard.latin.utils.prefs
import vidyullekha.keyboard.latin.utils.protectedPrefs
import vidyullekha.keyboard.settings.SettingsActivity
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object BackupManager {
    private const val TAG = "BackupManager"
    private const val MANIFEST_ENTRY = "manifest.json"
    private const val SETTINGS_ENTRY = "settings.json"
    private const val CLIPBOARD_ENTRY = "clipboard.json"
    private const val LAYOUTS_PREFIX = "layouts/"
    private const val APPEARANCE_PREFIX = "appearance/"
    private const val DICTIONARIES_DICTS_PREFIX = "dictionaries/dicts/"
    private const val DICTIONARIES_HISTORY_PREFIX = "dictionaries/history/"
    private const val DICTIONARIES_BLACKLISTS_PREFIX = "dictionaries/blacklists/"
    private const val CLIPBOARD_FILES_PREFIX = "clipboard_files/"

    private val appearanceFileRegex = Regex("^(custom_font|custom_emoji_font|custom_background_image(_landscape)?(_night)?)$")
    private val historyFileRegex = Regex("^UserHistoryDictionary.*\\.(body|header)$")

    fun exportBackup(context: Context, uri: Uri, categories: Set<BackupCategory>): BackupManifest {
        require(categories.isNotEmpty()) { "No backup categories selected" }
        val cr = context.contentResolver
        val filesDir = context.filesDir ?: throw IllegalStateException("filesDir is null")
        val protectedFilesDir = DeviceProtectedUtils.getFilesDir(context)
        val clipboardEntries = if (BackupCategory.CLIPBOARD in categories) {
            ClipboardDao.getInstance(context)?.getAll()?.map {
                ClipboardBackupEntry(
                    timestamp = it.timeStamp,
                    pinned = it.isPinned,
                    text = it.text,
                    filename = it.filename,
                    mimeTypes = it.mimeTypes,
                )
            }.orEmpty()
        } else {
            emptyList()
        }
        val output = cr.openOutputStream(uri)
            ?: throw IllegalStateException("Could not open destination for writing")
        return output.use { os ->
            exportToStream(
                output = os,
                categories = categories,
                prefsMap = context.prefs().all,
                protectedPrefsMap = context.protectedPrefs().all,
                filesDir = filesDir,
                protectedFilesDir = protectedFilesDir,
                clipboardEntries = clipboardEntries,
            )
        }
    }

    fun inspectBackup(context: Context, uri: Uri): BackupInspection {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open backup file")
        return input.use { inspectStream(it, BuildConfig.VERSION_CODE) }
    }

    fun restoreBackup(
        context: Context,
        uri: Uri,
        selectedCategories: Set<BackupCategory>,
    ): RestoreResult {
        require(selectedCategories.isNotEmpty()) { "No restore categories selected" }
        val filesDir = context.filesDir ?: throw IllegalStateException("filesDir is null")
        val protectedFilesDir = DeviceProtectedUtils.getFilesDir(context)
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open backup file")

        val dao = if (BackupCategory.CLIPBOARD in selectedCategories) ClipboardDao.getInstance(context) else null
        val previousClips: List<ClipboardBackupEntry>? = dao?.getAll()?.map {
            ClipboardBackupEntry(
                timestamp = it.timeStamp,
                pinned = it.isPinned,
                text = it.text,
                filename = it.filename,
                mimeTypes = it.mimeTypes?.toList(),
            )
        }
        var listenerStopped = false

        return try {
            input.use { stream ->
                restoreFromStream(
                    input = stream,
                    selectedCategories = selectedCategories,
                    prefs = context.prefs(),
                    protectedPrefs = context.protectedPrefs(),
                    filesDir = filesDir,
                    protectedFilesDir = protectedFilesDir,
                    cacheDir = context.cacheDir,
                    currentAppVersionCode = BuildConfig.VERSION_CODE,
                    clipboardRestoreHandler = if (dao != null) { entries ->
                        dao.clear()
                        entries.forEach { entry ->
                            dao.insertNewEntry(
                                entry.timestamp,
                                entry.pinned,
                                entry.text,
                                entry.filename,
                                entry.mimeTypes,
                                null,
                            )
                        }
                        dao.cleanupFiles(context.prefs())
                    } else null,
                    clipboardRollbackHandler = if (dao != null && previousClips != null) {
                        {
                            dao.clear()
                            previousClips.forEach { entry ->
                                dao.insertNewEntry(
                                    entry.timestamp,
                                    entry.pinned,
                                    entry.text,
                                    entry.filename,
                                    entry.mimeTypes,
                                    null,
                                )
                            }
                        }
                    } else null,
                    beforeSettingsWrite = {
                        Settings.getInstance().stopListener()
                        listenerStopped = true
                    },
                )
            }
        } catch (t: Throwable) {
            if (listenerStopped) {
                runCatching { Settings.getInstance().startListener() }
            }
            throw t
        }
    }

    /** Must be called on the main thread after [restoreBackup] succeeds. */
    fun applyPostRestoreReloads(context: Context, restoredCategories: Set<BackupCategory>) {
        if (BackupCategory.SETTINGS in restoredCategories) {
            checkVersionUpgrade(context)
            Settings.getInstance().startListener()
            val settings = Settings.getInstance()
            if (Settings.getValues() != null) {
                settings.onSharedPreferenceChanged(context.prefs(), null)
            } else {
                settings.loadSettings(context)
            }
            SubtypeSettings.reloadEnabledSubtypes(context)
            SupportedEmojis.load(context)
        }
        if (BackupCategory.SETTINGS in restoredCategories || BackupCategory.LAYOUTS in restoredCategories) {
            LayoutUtilsCustom.onLayoutFileChanged()
            LayoutUtilsCustom.removeMissingLayouts(context)
        }
        if (BackupCategory.APPEARANCE in restoredCategories) {
            KeyboardTypeface.clearCache()
            Settings.clearCachedBackgroundImages()
        }
        if (BackupCategory.DICTIONARIES in restoredCategories) {
            context.sendBroadcast(Intent(DictionaryPackConstants.NEW_DICTIONARY_INTENT_ACTION))
        }
        KeyboardSwitcher.getInstance().setThemeNeedsReload()
        (context.getActivity() as? SettingsActivity)?.prefChanged()
    }

    internal fun exportToStream(
        output: OutputStream,
        categories: Set<BackupCategory>,
        prefsMap: Map<String?, Any?>,
        protectedPrefsMap: Map<String?, Any?>,
        filesDir: File,
        protectedFilesDir: File,
        clipboardEntries: List<ClipboardBackupEntry>,
        appVersionCode: Int = BuildConfig.VERSION_CODE,
        appVersionName: String = BuildConfig.VERSION_NAME,
        packageName: String = BuildConfig.APPLICATION_ID,
        nowMillis: Long = System.currentTimeMillis(),
    ): BackupManifest {
        val manifest = BackupManifest(
            formatVersion = BACKUP_FORMAT_VERSION,
            appVersionCode = appVersionCode,
            appVersionName = appVersionName,
            packageName = packageName,
            createdAtMillis = nowMillis,
            categories = categories.mapTo(sortedSetOf()) { it.name },
        )

        ZipOutputStream(output.buffered()).use { zip ->
            writeJsonEntry(zip, MANIFEST_ENTRY, backupJson.encodeToString(manifest))

            if (BackupCategory.SETTINGS in categories) {
                val payload = BackupPreferences(
                    prefs = BackupPrefSchema.fromPreferencesMap(prefsMap),
                    protectedPrefs = BackupPrefSchema.fromPreferencesMap(protectedPrefsMap),
                )
                writeJsonEntry(zip, SETTINGS_ENTRY, backupJson.encodeToString(payload))
            }

            if (BackupCategory.LAYOUTS in categories) {
                val layoutsDir = File(protectedFilesDir, "layouts")
                writeDirectoryTree(zip, layoutsDir, LAYOUTS_PREFIX)
            }

            if (BackupCategory.APPEARANCE in categories) {
                protectedFilesDir.listFiles()?.forEach { file ->
                    if (file.isFile && appearanceFileRegex.matches(file.name)) {
                        writeFileEntry(zip, APPEARANCE_PREFIX + file.name, file)
                    }
                }
            }

            if (BackupCategory.DICTIONARIES in categories) {
                val dictsDir = File(filesDir, "dicts")
                writeDirectoryTree(zip, dictsDir, DICTIONARIES_DICTS_PREFIX) {
                    it.name.endsWith(DictionaryInfoUtils.USER_DICTIONARY_SUFFIX)
                }
                filesDir.listFiles()?.forEach { child ->
                    if (child.isDirectory && child.name.startsWith("UserHistoryDictionary")) {
                        writeDirectoryTree(
                            zip,
                            child,
                            "$DICTIONARIES_HISTORY_PREFIX${child.name}/",
                        ) { historyFileRegex.matches(it.name) }
                    }
                }
                val blacklistsDir = File(filesDir, "blacklists")
                writeDirectoryTree(zip, blacklistsDir, DICTIONARIES_BLACKLISTS_PREFIX) {
                    it.name.endsWith(".txt")
                }
            }

            if (BackupCategory.CLIPBOARD in categories) {
                writeJsonEntry(zip, CLIPBOARD_ENTRY, backupJson.encodeToString(clipboardEntries))
                val clipDir = File(filesDir, "clipboard")
                if (clipDir.isDirectory) {
                    val referencedFiles = clipboardEntries.mapNotNull { it.filename }.toSet()
                    clipDir.listFiles()?.forEach { file ->
                        if (file.isFile && file.name in referencedFiles) {
                            writeFileEntry(zip, CLIPBOARD_FILES_PREFIX + file.name, file)
                        }
                    }
                }
            }
        }
        return manifest
    }

    internal fun inspectStream(input: InputStream, currentAppVersionCode: Int): BackupInspection {
        var manifest: BackupManifest? = null
        val presentEntries = HashSet<String>()
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = normalizeEntryName(entry.name)
                    validateSafeRelativePath(name)
                    presentEntries.add(name)
                    if (name == MANIFEST_ENTRY) {
                        val raw = zip.readBytes().decodeToString()
                        manifest = backupJson.decodeFromString<BackupManifest>(raw)
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        val parsedManifest = manifest ?: throw IllegalArgumentException("Missing $MANIFEST_ENTRY in backup archive")
        val availableCategories = resolveAvailableCategories(parsedManifest, presentEntries)
        if (availableCategories.isEmpty()) {
            throw IllegalArgumentException("Backup archive contains no restorable categories")
        }
        return BackupInspection(
            manifest = parsedManifest,
            availableCategories = availableCategories,
            isFromNewerApp = parsedManifest.appVersionCode > currentAppVersionCode,
            isFromNewerFormat = parsedManifest.formatVersion > BACKUP_FORMAT_VERSION,
        )
    }

    internal fun restoreFromStream(
        input: InputStream,
        selectedCategories: Set<BackupCategory>,
        prefs: SharedPreferences,
        protectedPrefs: SharedPreferences,
        filesDir: File,
        protectedFilesDir: File,
        cacheDir: File,
        currentAppVersionCode: Int,
        clipboardRestoreHandler: ((List<ClipboardBackupEntry>) -> Unit)? = null,
        clipboardRollbackHandler: (() -> Unit)? = null,
        beforeSettingsWrite: (() -> Unit)? = null,
    ): RestoreResult {
        val runId = UUID.randomUUID().toString()
        val stagingDir = File(cacheDir, "backup_stage_$runId")
        val rollbackDir = File(cacheDir, "backup_rollback_$runId")
        stagingDir.mkdirs()
        rollbackDir.mkdirs()

        val oldPrefs = prefs.all.toMap()
        val oldProtectedPrefs = protectedPrefs.all.toMap()
        var settingsModified = false
        var layoutsBackedUp = false
        var appearanceBackedUp = false
        var dictsBackedUp = false
        var historyBackedUp = false
        var blacklistsBackedUp = false
        var clipboardFilesBackedUp = false
        var clipboardDbModified = false

        try {
            // 1. Extract and validate entire ZIP into staging before touching any live data.
            val presentEntries = HashSet<String>()
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = normalizeEntryName(entry.name)
                        validateSafeRelativePath(name)
                        val dest = resolveInsideDir(stagingDir, name)
                        FileUtils.copyStreamToNewFile(zip, dest)
                        presentEntries.add(name)
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }

            val manifestFile = File(stagingDir, MANIFEST_ENTRY)
            if (!manifestFile.isFile) {
                throw IllegalArgumentException("Missing $MANIFEST_ENTRY in backup archive")
            }
            val manifest = backupJson.decodeFromString<BackupManifest>(manifestFile.readText())
            val available = resolveAvailableCategories(manifest, presentEntries)
            val categoriesToRestore = selectedCategories intersect available
            if (categoriesToRestore.isEmpty()) {
                throw IllegalArgumentException("Selected categories are not present in backup archive")
            }

            // Pre-parse JSON payloads from staging so malformed JSON fails before live mutation.
            val parsedSettings: BackupPreferences? = if (BackupCategory.SETTINGS in categoriesToRestore) {
                val file = File(stagingDir, SETTINGS_ENTRY)
                if (!file.isFile) throw IllegalArgumentException("Missing $SETTINGS_ENTRY in backup archive")
                backupJson.decodeFromString<BackupPreferences>(file.readText())
            } else null

            val parsedClipboard: List<ClipboardBackupEntry>? = if (BackupCategory.CLIPBOARD in categoriesToRestore) {
                val file = File(stagingDir, CLIPBOARD_ENTRY)
                if (file.isFile) backupJson.decodeFromString<List<ClipboardBackupEntry>>(file.readText()) else emptyList()
            } else null

            var appliedPrefs = 0
            var coercedPrefs = 0
            var skippedPrefs = 0
            var restoredFiles = 0
            var restoredClips = 0

            // 2. Apply each selected category, snapshotting live state first for atomic rollback.
            if (BackupCategory.SETTINGS in categoriesToRestore && parsedSettings != null) {
                beforeSettingsWrite?.invoke()
                settingsModified = true
                val mainStats = BackupPrefSchema.applyPreferences(
                    source = parsedSettings.prefs,
                    target = prefs,
                    isMainPrefs = true,
                    sourceAppVersionCode = manifest.appVersionCode,
                    currentAppVersionCode = currentAppVersionCode,
                )
                val protectedStats = BackupPrefSchema.applyPreferences(
                    source = parsedSettings.protectedPrefs,
                    target = protectedPrefs,
                    isMainPrefs = false,
                    sourceAppVersionCode = manifest.appVersionCode,
                    currentAppVersionCode = currentAppVersionCode,
                )
                appliedPrefs = mainStats.applied + protectedStats.applied
                coercedPrefs = mainStats.coerced + protectedStats.coerced
                skippedPrefs = mainStats.skipped + protectedStats.skipped
            }

            if (BackupCategory.LAYOUTS in categoriesToRestore) {
                val liveLayouts = File(protectedFilesDir, "layouts")
                val rollbackLayouts = File(rollbackDir, "layouts")
                if (liveLayouts.exists()) {
                    copyDirectoryContents(liveLayouts, rollbackLayouts)
                }
                layoutsBackedUp = true
                liveLayouts.deleteRecursively()
                val stagedLayouts = File(stagingDir, "layouts")
                if (stagedLayouts.isDirectory) {
                    restoredFiles += copyDirectoryContents(stagedLayouts, liveLayouts)
                }
            }

            if (BackupCategory.APPEARANCE in categoriesToRestore) {
                val rollbackAppearance = File(rollbackDir, "appearance")
                rollbackAppearance.mkdirs()
                protectedFilesDir.listFiles()?.forEach { file ->
                    if (file.isFile && appearanceFileRegex.matches(file.name)) {
                        file.copyTo(File(rollbackAppearance, file.name), overwrite = true)
                        file.delete()
                    }
                }
                appearanceBackedUp = true
                val stagedAppearance = File(stagingDir, "appearance")
                if (stagedAppearance.isDirectory) {
                    stagedAppearance.listFiles()?.forEach { file ->
                        if (file.isFile && appearanceFileRegex.matches(file.name)) {
                            file.copyTo(File(protectedFilesDir, file.name), overwrite = true)
                            restoredFiles++
                        }
                    }
                }
            }

            if (BackupCategory.DICTIONARIES in categoriesToRestore) {
                val liveDicts = File(filesDir, "dicts")
                val rollbackDicts = File(rollbackDir, "dictionaries/dicts")
                if (liveDicts.isDirectory) {
                    copyDirectoryContents(liveDicts, rollbackDicts) {
                        it.name.endsWith(DictionaryInfoUtils.USER_DICTIONARY_SUFFIX)
                    }
                    liveDicts.walkBottomUp().forEach { file ->
                        if (file.isFile && file.name.endsWith(DictionaryInfoUtils.USER_DICTIONARY_SUFFIX)) {
                            file.delete()
                        }
                    }
                }
                dictsBackedUp = true
                val stagedDicts = File(stagingDir, "dictionaries/dicts")
                if (stagedDicts.isDirectory) {
                    restoredFiles += copyDirectoryContents(stagedDicts, liveDicts) {
                        it.name.endsWith(DictionaryInfoUtils.USER_DICTIONARY_SUFFIX)
                    }
                }

                val rollbackHistory = File(rollbackDir, "dictionaries/history")
                filesDir.listFiles()?.forEach { child ->
                    if (child.isDirectory && child.name.startsWith("UserHistoryDictionary")) {
                        copyDirectoryContents(child, File(rollbackHistory, child.name))
                        child.deleteRecursively()
                    }
                }
                historyBackedUp = true
                val stagedHistory = File(stagingDir, "dictionaries/history")
                if (stagedHistory.isDirectory) {
                    stagedHistory.listFiles()?.forEach { child ->
                        if (child.isDirectory && child.name.startsWith("UserHistoryDictionary")) {
                            restoredFiles += copyDirectoryContents(child, File(filesDir, child.name)) {
                                historyFileRegex.matches(it.name)
                            }
                        }
                    }
                }

                val liveBlacklists = File(filesDir, "blacklists")
                val rollbackBlacklists = File(rollbackDir, "dictionaries/blacklists")
                if (liveBlacklists.exists()) {
                    copyDirectoryContents(liveBlacklists, rollbackBlacklists)
                    liveBlacklists.deleteRecursively()
                }
                blacklistsBackedUp = true
                val stagedBlacklists = File(stagingDir, "dictionaries/blacklists")
                if (stagedBlacklists.isDirectory) {
                    restoredFiles += copyDirectoryContents(stagedBlacklists, liveBlacklists) {
                        it.name.endsWith(".txt")
                    }
                }
            }

            if (BackupCategory.CLIPBOARD in categoriesToRestore && parsedClipboard != null) {
                val liveClipDir = File(filesDir, "clipboard")
                val rollbackClipDir = File(rollbackDir, "clipboard_files")
                if (liveClipDir.exists()) {
                    copyDirectoryContents(liveClipDir, rollbackClipDir)
                }
                clipboardFilesBackedUp = true
                liveClipDir.deleteRecursively()
                liveClipDir.mkdirs()
                val stagedClipDir = File(stagingDir, "clipboard_files")
                if (stagedClipDir.isDirectory) {
                    restoredFiles += copyDirectoryContents(stagedClipDir, liveClipDir)
                }
                clipboardDbModified = true
                clipboardRestoreHandler?.invoke(parsedClipboard)
                restoredClips = parsedClipboard.size
            }

            return RestoreResult(
                restoredCategories = categoriesToRestore,
                appliedPrefs = appliedPrefs,
                coercedPrefs = coercedPrefs,
                skippedPrefs = skippedPrefs,
                restoredFiles = restoredFiles,
                restoredClips = restoredClips,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Error during restore, rolling back", t)
            if (settingsModified) {
                restoreRawPrefsMap(prefs, oldPrefs)
                restoreRawPrefsMap(protectedPrefs, oldProtectedPrefs)
            }
            if (layoutsBackedUp) {
                val liveLayouts = File(protectedFilesDir, "layouts")
                liveLayouts.deleteRecursively()
                val rb = File(rollbackDir, "layouts")
                if (rb.isDirectory) copyDirectoryContents(rb, liveLayouts)
            }
            if (appearanceBackedUp) {
                protectedFilesDir.listFiles()?.forEach { file ->
                    if (file.isFile && appearanceFileRegex.matches(file.name)) file.delete()
                }
                val rb = File(rollbackDir, "appearance")
                if (rb.isDirectory) copyDirectoryContents(rb, protectedFilesDir)
            }
            if (dictsBackedUp) {
                val liveDicts = File(filesDir, "dicts")
                liveDicts.walkBottomUp().forEach { file ->
                    if (file.isFile && file.name.endsWith(DictionaryInfoUtils.USER_DICTIONARY_SUFFIX)) {
                        file.delete()
                    }
                }
                val rb = File(rollbackDir, "dictionaries/dicts")
                if (rb.isDirectory) copyDirectoryContents(rb, liveDicts)
            }
            if (historyBackedUp) {
                filesDir.listFiles()?.forEach { child ->
                    if (child.isDirectory && child.name.startsWith("UserHistoryDictionary")) {
                        child.deleteRecursively()
                    }
                }
                val rb = File(rollbackDir, "dictionaries/history")
                if (rb.isDirectory) copyDirectoryContents(rb, filesDir)
            }
            if (blacklistsBackedUp) {
                val liveBlacklists = File(filesDir, "blacklists")
                liveBlacklists.deleteRecursively()
                val rb = File(rollbackDir, "dictionaries/blacklists")
                if (rb.isDirectory) copyDirectoryContents(rb, liveBlacklists)
            }
            if (clipboardFilesBackedUp) {
                val liveClipDir = File(filesDir, "clipboard")
                liveClipDir.deleteRecursively()
                val rb = File(rollbackDir, "clipboard_files")
                if (rb.isDirectory) copyDirectoryContents(rb, liveClipDir)
            }
            if (clipboardDbModified) {
                runCatching { clipboardRollbackHandler?.invoke() }
            }
            throw t
        } finally {
            stagingDir.deleteRecursively()
            rollbackDir.deleteRecursively()
        }
    }

    private fun resolveAvailableCategories(
        manifest: BackupManifest,
        presentEntries: Set<String>,
    ): Set<BackupCategory> {
        val result = sortedSetOf<BackupCategory>()
        manifest.categories.forEach { raw ->
            BackupCategory.entries.firstOrNull { it.name == raw }?.let { result.add(it) }
        }
        if (SETTINGS_ENTRY in presentEntries) result.add(BackupCategory.SETTINGS)
        if (presentEntries.any { it.startsWith(LAYOUTS_PREFIX) }) result.add(BackupCategory.LAYOUTS)
        if (presentEntries.any { it.startsWith(APPEARANCE_PREFIX) }) result.add(BackupCategory.APPEARANCE)
        if (presentEntries.any {
                it.startsWith(DICTIONARIES_DICTS_PREFIX)
                    || it.startsWith(DICTIONARIES_HISTORY_PREFIX)
                    || it.startsWith(DICTIONARIES_BLACKLISTS_PREFIX)
            }
        ) {
            result.add(BackupCategory.DICTIONARIES)
        }
        if (CLIPBOARD_ENTRY in presentEntries) result.add(BackupCategory.CLIPBOARD)
        return result
    }

    private fun normalizeEntryName(name: String): String = name.replace('\\', '/')

    private fun validateSafeRelativePath(name: String) {
        if (name.isEmpty() || name.startsWith("/") || name.contains(":")) {
            throw SecurityException("Unsafe backup entry path: $name")
        }
        val segments = name.split('/')
        if (segments.any { it == ".." || it == "." || it.isEmpty() }) {
            throw SecurityException("Unsafe backup entry path: $name")
        }
    }

    private fun resolveInsideDir(baseDir: File, relativeName: String): File {
        val target = File(baseDir, relativeName)
        val canonicalBase = baseDir.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalBase.path + File.separator)) {
            throw SecurityException("Zip entry escapes target dir: $relativeName")
        }
        return target
    }

    private fun writeJsonEntry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun writeFileEntry(zip: ZipOutputStream, entryName: String, file: File) {
        zip.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).buffered().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private fun writeDirectoryTree(
        zip: ZipOutputStream,
        dir: File,
        entryPrefix: String,
        filter: (File) -> Boolean = { true },
    ) {
        if (!dir.isDirectory) return
        dir.walkTopDown().forEach { file ->
            if (!file.isFile || !filter(file)) return@forEach
            val rel = file.relativeTo(dir).path.replace(File.separatorChar, '/')
            writeFileEntry(zip, entryPrefix + rel, file)
        }
    }

    private fun copyDirectoryContents(
        sourceDir: File,
        destDir: File,
        filter: (File) -> Boolean = { true },
    ): Int {
        if (!sourceDir.isDirectory) return 0
        var copied = 0
        sourceDir.walkTopDown().forEach { file ->
            if (!file.isFile || !filter(file)) return@forEach
            val rel = file.relativeTo(sourceDir).path
            val target = File(destDir, rel)
            target.parentFile?.mkdirs()
            FileInputStream(file).use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output)
                }
            }
            copied++
        }
        return copied
    }

    @SuppressLint("ApplySharedPref")
    private fun restoreRawPrefsMap(prefs: SharedPreferences, oldValues: Map<String, Any?>) {
        val editor = prefs.edit()
        editor.clear()
        oldValues.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        editor.commit()
    }
}
