// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.latin.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val BACKUP_FORMAT_VERSION = 1

val backupJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = true
    coerceInputValues = true
    prettyPrint = true
}

enum class BackupCategory {
    SETTINGS,
    LAYOUTS,
    APPEARANCE,
    DICTIONARIES,
    CLIPBOARD,
}

@Serializable
data class BackupManifest(
    val formatVersion: Int = BACKUP_FORMAT_VERSION,
    val appVersionCode: Int = 0,
    val appVersionName: String = "",
    val packageName: String = "",
    val createdAtMillis: Long = 0L,
    val categories: Set<String> = emptySet(),
)

@Serializable
data class TypedPrefValue(
    val type: String,
    val booleanValue: Boolean? = null,
    val intValue: Int? = null,
    val longValue: Long? = null,
    val floatValue: Float? = null,
    val stringValue: String? = null,
    val stringSetValue: Set<String>? = null,
)

@Serializable
data class BackupPreferences(
    val prefs: Map<String, TypedPrefValue> = emptyMap(),
    val protectedPrefs: Map<String, TypedPrefValue> = emptyMap(),
)

@Serializable
data class ClipboardBackupEntry(
    val timestamp: Long = 0L,
    val pinned: Boolean = false,
    val text: String? = null,
    val filename: String? = null,
    val mimeTypes: List<String>? = null,
)

data class BackupInspection(
    val manifest: BackupManifest,
    val availableCategories: Set<BackupCategory>,
    val isFromNewerApp: Boolean,
    val isFromNewerFormat: Boolean,
)

data class PrefApplyStats(
    val applied: Int = 0,
    val coerced: Int = 0,
    val skipped: Int = 0,
)

data class RestoreResult(
    val restoredCategories: Set<BackupCategory>,
    val appliedPrefs: Int = 0,
    val coercedPrefs: Int = 0,
    val skippedPrefs: Int = 0,
    val restoredFiles: Int = 0,
    val restoredClips: Int = 0,
)
