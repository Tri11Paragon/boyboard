package org.futo.inputmethod.latin.uix.settings.pages

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.LocalNavController
import org.futo.inputmethod.latin.uix.SettingsExporter
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly

/**
 * Import / export configuration — rendered through the Boyboard row
 * components (see docs/boyboard-settings-ui.md). FUTO puts no icons on this
 * page, so none are added; both rows get the standard arrow. The export
 * screen itself and the import flow stay FUTO's.
 */

val MiscMenu = UserSettingsMenu(
    title = R.string.misc_settings_title,
    navPath = "misc", registerNavPath = true,
    settings = listOf(
        userSettingDecorationOnly {
            ScreenTitle(stringResource(R.string.settings_export_configuration_title))
        },

        UserSetting(
            name = R.string.settings_export_configuration,
            subtitle = R.string.settings_export_configuration_subtitle,
            searchTags = R.string.settings_import_export_tags,
        ) {
            val nav = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.settings_export_configuration),
                subtitle = stringResource(R.string.settings_export_configuration_subtitle),
                onClick = { nav?.navigate("exportingcfg") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
        UserSetting(
            name = R.string.settings_import_configuration,
            subtitle = R.string.settings_import_configuration_subtitle,
            searchTags = R.string.settings_import_export_tags,
        ) {
            val context = LocalContext.current
            BoyboardRow(
                title = stringResource(R.string.settings_import_configuration),
                subtitle = stringResource(R.string.settings_import_configuration_subtitle),
                onClick = { SettingsExporter.triggerImportSettings(context) },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
    )
)