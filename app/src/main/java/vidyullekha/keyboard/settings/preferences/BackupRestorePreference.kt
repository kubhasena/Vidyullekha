// SPDX-License-Identifier: GPL-3.0-only
package vidyullekha.keyboard.settings.preferences

import androidx.compose.runtime.Composable
import vidyullekha.keyboard.latin.utils.NextScreenIcon
import vidyullekha.keyboard.settings.Setting
import vidyullekha.keyboard.settings.SettingsDestination

@Composable
fun BackupRestorePreference(setting: Setting) {
    Preference(
        name = setting.title,
        onClick = { SettingsDestination.navigateTo(SettingsDestination.BackupRestore) },
    ) { NextScreenIcon() }
}
