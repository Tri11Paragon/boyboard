package org.futo.inputmethod.latin.uix.settings.pages

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.stringResource
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.uix.LocalNavController
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRowIcon
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardToggleRow
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsBool
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly

/**
 * Predictive text settings — rendered through the Boyboard row components
 * (see docs/boyboard-settings-ui.md). The `UserSetting(name = …)` shells are
 * kept so the search index and visibility checks stay FUTO's; only each
 * entry's row rendering is Boyboard's.
 *
 * Icon rule: a page with icons gives every row one, so text aligns at 60 dp.
 * Nav rows keep FUTO's icons (cpu, code, book, file_text); autocorrect keeps
 * `icon_spellcheck`; the suggestion/prediction toggles use `eye`,
 * `edit_text` and `text_prediction`; the transformer and key-hit toggles use
 * the fork's own `boyboard_transformer` / `boyboard_keytap` line art.
 *
 * FUTO draws the nav rows here with the Home* styles (coloured circle
 * icons, no trailing arrow); Boyboard renders subpage nav rows like the
 * voice-input page instead — plain tinted icon plus an arrow — so the fork
 * reads consistently. The coloured circles stay on the main page, which is
 * untouched.
 */

private val visibilityCheckLMEnabled = @Composable {
    useSharedPrefsBool(Settings.PREF_KEY_USE_TRANSFORMER_LM, true).value
}

val PredictiveTextMenu = UserSettingsMenu(
    title = R.string.prediction_settings_title,
    navPath = "predictiveText", registerNavPath = true,
    settings = listOf(
        UserSetting(
            name = R.string.prediction_settings_transformer,
        ) {
            val transformer = useSharedPrefsBool(Settings.PREF_KEY_USE_TRANSFORMER_LM, true)
            BoyboardToggleRow(
                title = stringResource(R.string.prediction_settings_transformer),
                checked = transformer.value,
                icon = { BoyboardRowIcon(R.drawable.boyboard_transformer) },
                onChange = { transformer.setValue(it) },
            )
        },

        // if(transformerLmEnabled) {
        //userSettingToggleDataStore(
        //    title = R.string.prediction_settings_transformer_finetuning,
        //    subtitle = R.string.prediction_settings_transformer_finetuning_subtitle,
        //    setting = USE_TRANSFORMER_FINETUNING
        //).copy(visibilityCheck = visibilityCheckLMEnabled),

        UserSetting(
            name = R.string.prediction_settings_transformer_models,
            visibilityCheck = visibilityCheckLMEnabled,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.prediction_settings_transformer_models),
                icon = { BoyboardRowIcon(R.drawable.cpu) },
                onClick = { navController?.navigate("models") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        UserSetting(
            name = R.string.prediction_settings_transformer_advanced_params,
            visibilityCheck = visibilityCheckLMEnabled,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.prediction_settings_transformer_advanced_params),
                icon = { BoyboardRowIcon(R.drawable.code) },
                onClick = { navController?.navigate("advancedparams") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        userSettingDecorationOnly { Tip(stringResource(R.string.prediction_settings_transformer_alpha_notice)) }
            .copy(visibilityCheck = visibilityCheckLMEnabled),
        // }

        UserSetting(
            name = R.string.edit_personal_dictionary,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.edit_personal_dictionary),
                icon = { BoyboardRowIcon(R.drawable.book) },
                onClick = { navController?.navigate("pdict") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        UserSetting(
            name = R.string.typing_history_title,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.typing_history_title),
                subtitle = stringResource(R.string.typing_history_summary),
                icon = { BoyboardRowIcon(R.drawable.history) },
                onClick = { navController?.navigate("typingHistory") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        UserSetting(
            name = R.string.prediction_settings_word_blacklist,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.prediction_settings_word_blacklist),
                icon = { BoyboardRowIcon(R.drawable.file_text) },
                onClick = { navController?.navigate("blacklist") },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        // TODO: It doesn't make a lot of sense in the case of having autocorrect on but show_suggestions off
        UserSetting(
            name = R.string.auto_correction,
            subtitle = R.string.auto_correction_summary,
            searchTags = R.string.auto_correction_tags,
        ) {
            val autocorrect = useSharedPrefsBool(Settings.PREF_AUTO_CORRECTION, true)
            BoyboardToggleRow(
                title = stringResource(R.string.auto_correction),
                subtitle = stringResource(R.string.auto_correction_summary),
                checked = autocorrect.value,
                icon = { BoyboardRowIcon(R.drawable.icon_spellcheck) },
                onChange = { autocorrect.setValue(it) },
            )
        },

        UserSetting(
            name = R.string.prediction_settings_smart_keyhit_detection,
            subtitle = R.string.prediction_settings_smart_keyhit_detection_subtitle,
        ) {
            val keyhit = useSharedPrefsBool(Settings.PREF_USE_DICT_KEY_BOOSTING, true)
            BoyboardToggleRow(
                title = stringResource(R.string.prediction_settings_smart_keyhit_detection),
                subtitle = stringResource(R.string.prediction_settings_smart_keyhit_detection_subtitle),
                checked = keyhit.value,
                icon = { BoyboardRowIcon(R.drawable.boyboard_keytap) },
                onChange = { keyhit.setValue(it) },
            )
        },

        UserSetting(
            name = R.string.prefs_show_suggestions,
            subtitle = R.string.prefs_show_suggestions_summary,
        ) {
            val suggestions = useSharedPrefsBool(Settings.PREF_SHOW_SUGGESTIONS, true)
            BoyboardToggleRow(
                title = stringResource(R.string.prefs_show_suggestions),
                subtitle = stringResource(R.string.prefs_show_suggestions_summary),
                checked = suggestions.value,
                icon = { BoyboardRowIcon(R.drawable.eye) },
                onChange = { suggestions.setValue(it) },
            )
        },

        UserSetting(
            name = R.string.use_personalized_dicts,
            subtitle = R.string.use_personalized_dicts_summary,
        ) {
            val personal = useSharedPrefsBool(Settings.PREF_KEY_USE_PERSONALIZED_DICTS, true)
            BoyboardToggleRow(
                title = stringResource(R.string.use_personalized_dicts),
                subtitle = stringResource(R.string.use_personalized_dicts_summary),
                checked = personal.value,
                icon = { BoyboardRowIcon(R.drawable.edit_text) },
                onChange = { personal.setValue(it) },
            )
        },

        //if(!transformerLmEnabled) {
        UserSetting(
            name = R.string.bigram_prediction,
            subtitle = R.string.bigram_prediction_summary,
            visibilityCheck = {
                // Opposite of visibilityCheckLMEnabled
                !useSharedPrefsBool(Settings.PREF_KEY_USE_TRANSFORMER_LM, true).value
            },
        ) {
            val bigram = useSharedPrefsBool(
                Settings.PREF_BIGRAM_PREDICTIONS,
                booleanResource(R.bool.config_default_next_word_prediction),
            )
            BoyboardToggleRow(
                title = stringResource(R.string.bigram_prediction),
                subtitle = stringResource(R.string.bigram_prediction_summary),
                checked = bigram.value,
                icon = { BoyboardRowIcon(R.drawable.text_prediction) },
                onChange = { bigram.setValue(it) },
            )
        }
        //}
    )
)