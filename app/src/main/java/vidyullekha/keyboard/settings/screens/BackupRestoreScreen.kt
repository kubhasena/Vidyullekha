// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.settings.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vidyullekha.keyboard.latin.R
import vidyullekha.keyboard.latin.backup.BackupCategory
import vidyullekha.keyboard.latin.backup.BackupInspection
import vidyullekha.keyboard.latin.backup.BackupManager
import vidyullekha.keyboard.latin.utils.IntentUtils
import vidyullekha.keyboard.latin.utils.Log
import vidyullekha.keyboard.latin.utils.Theme
import vidyullekha.keyboard.latin.utils.previewDark
import vidyullekha.keyboard.settings.SearchSettingsScreen
import vidyullekha.keyboard.settings.SettingsActivity
import vidyullekha.keyboard.settings.SettingsContainer
import vidyullekha.keyboard.settings.dialogs.InfoDialog
import vidyullekha.keyboard.settings.dialogs.ThreeButtonAlertDialog
import vidyullekha.keyboard.settings.filePicker
import vidyullekha.keyboard.settings.preferences.PreferenceCategory
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val TAG = "BackupRestoreScreen"

@Composable
fun BackupRestoreScreen(
    onClickBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedExportCategories by rememberSaveable { mutableStateOf(BackupCategory.entries.toSet()) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var infoMessage by rememberSaveable { mutableStateOf<String?>(null) }

    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var pendingInspection by remember { mutableStateOf<BackupInspection?>(null) }
    var selectedImportCategories by remember { mutableStateOf<Set<BackupCategory>>(emptySet()) }

    val exportLauncher = filePicker { uri ->
        val categoriesToExport = selectedExportCategories
        if (categoriesToExport.isEmpty()) return@filePicker
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    BackupManager.exportBackup(ctx, uri, categoriesToExport)
                }
                Toast.makeText(ctx, ctx.getString(R.string.backup_saved), Toast.LENGTH_LONG).show()
            } catch (t: Throwable) {
                Log.w(TAG, "error during backup export", t)
                errorMessage = ctx.getString(R.string.backup_error, t.message ?: t.javaClass.simpleName)
            } finally {
                busy = false
            }
        }
    }

    val importLauncher = filePicker { uri ->
        busy = true
        scope.launch {
            try {
                val inspection = withContext(Dispatchers.IO) {
                    BackupManager.inspectBackup(ctx, uri)
                }
                pendingUri = uri
                pendingInspection = inspection
                selectedImportCategories = inspection.availableCategories
            } catch (t: Throwable) {
                Log.w(TAG, "error inspecting backup", t)
                errorMessage = ctx.getString(R.string.backup_invalid_file, t.message ?: t.javaClass.simpleName)
            } finally {
                busy = false
            }
        }
    }

    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.backup_restore_title),
        settings = emptyList(),
    ) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) { innerPadding ->
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
            ) {
                if (busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                PreferenceCategory(stringResource(R.string.backup_export_title))
                Text(
                    text = stringResource(R.string.backup_export_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )

                BackupCategory.entries.forEach { category ->
                    CategoryCheckboxRow(
                        category = category,
                        checked = category in selectedExportCategories,
                        enabled = !busy,
                        onToggle = { checked ->
                            selectedExportCategories = if (checked) {
                                selectedExportCategories + category
                            } else {
                                selectedExportCategories - category
                            }
                        },
                    )
                }

                Button(
                    onClick = {
                        val currentDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                            .format(Calendar.getInstance().time)
                        val fileName = ctx.getString(R.string.english_ime_name)
                            .replace(" ", "_") + "_backup_$currentDate.zip"
                        val intent = IntentUtils.getResolvableTypeIntent(ctx, "application/zip")
                            .setAction(Intent.ACTION_CREATE_DOCUMENT)
                            .putExtra(Intent.EXTRA_TITLE, fileName)
                        exportLauncher.launch(intent)
                    },
                    enabled = !busy && selectedExportCategories.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(stringResource(R.string.button_export_backup))
                }

                PreferenceCategory(stringResource(R.string.backup_import_title))
                Text(
                    text = stringResource(R.string.backup_import_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )

                OutlinedButton(
                    onClick = {
                        val intent = IntentUtils.getResolvableTypeIntent(ctx, "application/zip")
                            .setAction(Intent.ACTION_OPEN_DOCUMENT)
                        importLauncher.launch(intent)
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(stringResource(R.string.button_import_backup))
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    val inspection = pendingInspection
    val uriToRestore = pendingUri
    if (inspection != null && uriToRestore != null) {
        val dateText = remember(inspection.manifest.createdAtMillis) {
            if (inspection.manifest.createdAtMillis > 0L) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(inspection.manifest.createdAtMillis))
            } else {
                "?"
            }
        }
        val appVersionText = inspection.manifest.appVersionName.ifBlank {
            inspection.manifest.appVersionCode.toString()
        }
        val sourcePackageText = inspection.manifest.packageName.ifBlank { "Vidyullekha" }

        ThreeButtonAlertDialog(
            onDismissRequest = {
                pendingInspection = null
                pendingUri = null
            },
            title = { Text(stringResource(R.string.backup_restore_dialog_title)) },
            scrollContent = true,
            confirmButtonText = stringResource(R.string.button_restore),
            checkOk = { selectedImportCategories.isNotEmpty() && !busy },
            onConfirmed = {
                val categoriesToRestore = selectedImportCategories
                pendingInspection = null
                pendingUri = null
                busy = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            BackupManager.restoreBackup(ctx, uriToRestore, categoriesToRestore)
                        }
                        BackupManager.applyPostRestoreReloads(ctx, result.restoredCategories)
                        if (result.skippedPrefs > 0) {
                            infoMessage = ctx.getString(R.string.backup_restored_with_skipped, result.skippedPrefs)
                        } else {
                            Toast.makeText(ctx, ctx.getString(R.string.backup_restored), Toast.LENGTH_LONG).show()
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "error during backup restore", t)
                        errorMessage = ctx.getString(R.string.restore_error, t.message ?: t.javaClass.simpleName)
                    } finally {
                        busy = false
                    }
                }
            },
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(
                            R.string.backup_restore_info,
                            sourcePackageText,
                            appVersionText,
                            dateText,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (inspection.isFromNewerApp || inspection.isFromNewerFormat) {
                        Text(
                            text = stringResource(R.string.backup_newer_version_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    BackupCategory.entries
                        .filter { it in inspection.availableCategories }
                        .forEach { category ->
                            CategoryCheckboxRow(
                                category = category,
                                checked = category in selectedImportCategories,
                                enabled = !busy,
                                onToggle = { checked ->
                                    selectedImportCategories = if (checked) {
                                        selectedImportCategories + category
                                    } else {
                                        selectedImportCategories - category
                                    }
                                },
                            )
                        }
                    Text(
                        text = stringResource(R.string.backup_restore_overwrite_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }

    errorMessage?.let { msg ->
        InfoDialog(msg) { errorMessage = null }
    }
    infoMessage?.let { msg ->
        InfoDialog(msg) { infoMessage = null }
    }
}

@Composable
private fun CategoryCheckboxRow(
    category: BackupCategory,
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val (titleRes, summaryRes) = when (category) {
        BackupCategory.SETTINGS -> R.string.backup_category_settings to R.string.backup_category_settings_summary
        BackupCategory.LAYOUTS -> R.string.backup_category_layouts to R.string.backup_category_layouts_summary
        BackupCategory.APPEARANCE -> R.string.backup_category_appearance to R.string.backup_category_appearance_summary
        BackupCategory.DICTIONARIES -> R.string.backup_category_dictionaries to R.string.backup_category_dictionaries_summary
        BackupCategory.CLIPBOARD -> R.string.backup_category_clipboard to R.string.backup_category_clipboard_summary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onToggle(!checked) }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = if (enabled) onToggle else null,
            enabled = enabled,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(summaryRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Preview
@Composable
private fun PreviewBackupRestoreScreen() {
    SettingsActivity.settingsContainer = SettingsContainer(LocalContext.current)
    Theme(previewDark) {
        Surface {
            BackupRestoreScreen(onClickBack = {})
        }
    }
}
