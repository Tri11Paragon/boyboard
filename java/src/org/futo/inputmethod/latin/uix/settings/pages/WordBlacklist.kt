package org.futo.inputmethod.latin.uix.settings.pages

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.uix.LocalNavController
import org.futo.inputmethod.latin.uix.SUGGESTION_BLACKLIST
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardToggleRow
import org.futo.inputmethod.latin.uix.settings.useDataStore
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsBool

/**
 * Word blacklist settings — rendered through the Boyboard row components
 * (see docs/boyboard-settings-ui.md). FUTO puts no icons on this page, so
 * none are added: every row's text starts at 16 dp. The `UserSetting` shells
 * (search index, visibility checks) and the full editor screen's structure
 * stay FUTO's.
 */

@Composable
fun BlacklistedWord(word: String, remove: () -> Unit) {
    BoyboardRow(title = word) {
        IconButton(onClick = remove) {
            Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.prediction_settings_word_blacklist_remove_word_from_blacklist))
        }
    }
}

private val blockOffensiveWordsSetting = UserSetting(
    name = R.string.prefs_block_potentially_offensive_title,
    subtitle = R.string.prefs_block_potentially_offensive_summary,
    searchTags = R.string.prefs_block_potentially_offensive_tags,
) {
    val legacyDefault = useSharedPrefsBool(Settings.PREF_BLOCK_POTENTIALLY_OFFENSIVE_LEGACY, true).value
    val blockOffensive = useSharedPrefsBool(Settings.PREF_BLOCK_POTENTIALLY_OFFENSIVE_2, legacyDefault)
    BoyboardToggleRow(
        title = stringResource(R.string.prefs_block_potentially_offensive_title),
        subtitle = stringResource(R.string.prefs_block_potentially_offensive_summary),
        checked = blockOffensive.value,
        onChange = { blockOffensive.setValue(it) },
    )
}

private val blockSlursSetting = UserSetting(
    name = R.string.prefs_block_slurs_title,
    subtitle = R.string.prefs_block_slurs_summary,
    searchTags = R.string.prefs_block_potentially_offensive_tags,
    visibilityCheck = {
        val legacyVal = useSharedPrefsBool(Settings.PREF_BLOCK_POTENTIALLY_OFFENSIVE_LEGACY, true).value
        useSharedPrefsBool(Settings.PREF_BLOCK_POTENTIALLY_OFFENSIVE_2, legacyVal).value == false
    },
) {
    val legacyDefault = useSharedPrefsBool(Settings.PREF_BLOCK_POTENTIALLY_OFFENSIVE_LEGACY, true).value
    val blockSlurs = useSharedPrefsBool(Settings.PREF_BLOCK_SLURS, legacyDefault)
    BoyboardToggleRow(
        title = stringResource(R.string.prefs_block_slurs_title),
        subtitle = stringResource(R.string.prefs_block_slurs_summary),
        checked = blockSlurs.value,
        onChange = { blockSlurs.setValue(it) },
    )
}

val BlacklistScreenLite = UserSettingsMenu(
    title = R.string.prediction_settings_word_blacklist,
    navPath = "blacklist", registerNavPath = false,
    settings = listOf(
        blockOffensiveWordsSetting,
        blockSlursSetting,

        UserSetting(
            name = R.string.prediction_settings_word_blacklist_edit_blacklisted_words_title,
            subtitle = R.string.prediction_settings_word_blacklist_edit_blacklisted_words_subtitle,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.prediction_settings_word_blacklist_edit_blacklisted_words_title),
                subtitle = stringResource(R.string.prediction_settings_word_blacklist_edit_blacklisted_words_subtitle),
                onClick = { navController?.navigate("blacklist") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        }
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Preview
@Composable
fun BlacklistScreen(navController: NavHostController = rememberNavController()) {
    val context = LocalContext.current
    val (blacklistedWords, setBlacklistedWords) = useDataStore(key = SUGGESTION_BLACKLIST.key, default = SUGGESTION_BLACKLIST.default)

    var newWord by remember { mutableStateOf("") }
    ScrollableList {
        ScreenTitle(stringResource(R.string.prediction_settings_word_blacklist), showBack = true, navController)

        blockOffensiveWordsSetting.component()
        if(blockSlursSetting.visibilityCheck?.invoke() != false) {
            blockSlursSetting.component()
        }

        Row(modifier = Modifier.padding(16.dp, 16.dp, 0.dp, 0.dp)) {
            TextField(value = newWord, onValueChange = {newWord = it}, modifier = Modifier.weight(1.0f), label = {
                Text(stringResource(R.string.prediction_settings_word_blacklist_add))
            })
            IconButton(onClick = {
                val newSet = blacklistedWords.toMutableSet()
                newSet.add(newWord)
                setBlacklistedWords(newSet)
                newWord = ""
            }, modifier = Modifier.align(Alignment.CenterVertically)) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.prediction_settings_word_blacklist_add))
            }
        }

        if(blacklistedWords.isEmpty()) {
            Tip(stringResource(R.string.prediction_settings_word_blacklist_none))
        }
        blacklistedWords.forEach {
            BlacklistedWord(word = it) {
                val newSet = blacklistedWords.toMutableSet()
                newSet.remove(it)
                setBlacklistedWords(newSet)
            }
        }
    }
}


@Preview
@Composable
fun PreviewBlacklist() {
    Column {
        BlacklistedWord(word = "Hello") {

        }

        BlacklistedWord(word = "Goodbye") {

        }
    }
}