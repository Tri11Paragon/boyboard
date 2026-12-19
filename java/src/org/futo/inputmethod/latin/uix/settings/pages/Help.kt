package org.futo.inputmethod.latin.uix.settings.pages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.runBlocking
import org.futo.inputmethod.latin.BuildConfig
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.getSetting
import org.futo.inputmethod.latin.uix.setSetting
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly
import org.futo.inputmethod.updates.openURI

internal fun Context.copyToClipboard(text: CharSequence, label: String = "Copied Text") {
    val clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clipData = ClipData.newPlainText(label, text)
    clipboardManager.setPrimaryClip(clipData)
}

/**
 * Help / about — rendered through the Boyboard row components (see
 * docs/boyboard-settings-ui.md). FUTO puts no icons on this page, so none
 * are added; nav rows get the standard arrow. The version-code row's
 * developer easter-egg logic is FUTO's, kept verbatim.
 */
val HelpMenu = UserSettingsMenu(
    title = R.string.help_menu_title,
    navPath = "help", registerNavPath = true,
    settings = listOf(
        UserSetting(
            name = R.string.help_menu_version_name
        ) {
            val context = LocalContext.current
            BoyboardRow(
                title = stringResource(R.string.help_menu_version_name, BuildConfig.VERSION_NAME),
                onClick = {
                    context.copyToClipboard(BuildConfig.VERSION_NAME)
                },
            )
        },
        UserSetting(
            name = R.string.help_menu_version_code,
            searchTags = R.string.dev_settings_title
        ) {
            val context = LocalContext.current
            val numPresses = remember { mutableIntStateOf(0) }
            var lastToast: MutableState<Toast?> = remember { mutableStateOf(null) }
            BoyboardRow(
                title = stringResource(R.string.help_menu_version_code, BuildConfig.VERSION_CODE),
                onClick = {
                    val makeToast: (String) -> Unit = { text ->
                        Toast.makeText(context, text, Toast.LENGTH_SHORT).let {
                            lastToast.value?.cancel()
                            lastToast.value = it
                            it.show()
                        }
                    }
                    if(runBlocking { context.getSetting(IS_DEVELOPER) }) {
                        makeToast("You're already a developer")
                    } else {
                        numPresses.intValue += 1
                        if (numPresses.intValue > 3) {
                            val pressesUntilDeveloper = 8 - numPresses.intValue
                            if (pressesUntilDeveloper <= 0) {
                                makeToast("You're now a developer")
                                runBlocking { context.setSetting(IS_DEVELOPER, true) }
                            } else {
                                makeToast("You are $pressesUntilDeveloper steps until becoming a developer")
                            }
                        }
                    }
                },
            )
        },
        userSettingDecorationOnly {
            Tip(stringResource(
                    R.string.help_menu_version_tip,
                    BuildConfig.VERSION_NAME
                ))
        },

        UserSetting(
            name = R.string.help_menu_website,
            subtitle = R.string.help_menu_website_subtitle,
            searchTags = R.string.help_menu_website_tags,
        ) {
            val context = LocalContext.current
            BoyboardRow(
                title = stringResource(R.string.help_menu_website),
                subtitle = stringResource(R.string.help_menu_website_subtitle),
                onClick = { context.openURI("https://futo.tech/") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        UserSetting(
            name = R.string.help_menu_documentation,
            subtitle = R.string.help_menu_documentation_subtitle,
        ) {
            val context = LocalContext.current
            BoyboardRow(
                title = stringResource(R.string.help_menu_documentation),
                subtitle = stringResource(R.string.help_menu_documentation_subtitle),
                onClick = { context.openURI("https://docs.keyboard.futo.tech/") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
        UserSetting(
            name = R.string.help_menu_discord,
            subtitle = R.string.help_menu_discord_subtitle,
        ) {
            val context = LocalContext.current
            BoyboardRow(
                title = stringResource(R.string.help_menu_discord),
                subtitle = stringResource(R.string.help_menu_discord_subtitle),
                onClick = { context.openURI("https://keyboard.futo.tech/discord") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
        UserSetting(
            name = R.string.help_menu_futo_chat,
            subtitle = R.string.help_menu_futo_chat_subtitle,
        ) {
            val context = LocalContext.current
            BoyboardRow(
                title = stringResource(R.string.help_menu_futo_chat),
                subtitle = stringResource(R.string.help_menu_futo_chat_subtitle),
                onClick = { context.openURI("https://chat.futo.org/") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
        UserSetting(
            name = R.string.help_menu_github,
            subtitle = R.string.help_menu_github_subtitle,
        ) {
            val context = LocalContext.current
            BoyboardRow(
                title = stringResource(R.string.help_menu_github),
                subtitle = stringResource(R.string.help_menu_github_subtitle),
                onClick = { context.openURI("https://github.com/futo-org/android-keyboard/issues") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
        UserSetting(
            name = R.string.help_menu_email,
            subtitle = R.string.help_menu_email_subtitle,
            searchTags = R.string.help_menu_email_tags,
        ) {
            val context = LocalContext.current
            BoyboardRow(
                title = stringResource(R.string.help_menu_email),
                subtitle = stringResource(R.string.help_menu_email_subtitle),
                onClick = { context.openURI("mailto:keyboard@futo.org") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
    )
)