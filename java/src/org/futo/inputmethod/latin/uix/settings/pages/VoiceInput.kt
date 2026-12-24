package org.futo.inputmethod.latin.uix.settings.pages

import android.view.inputmethod.InputMethodManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.content.getSystemService
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.ANIMATE_BUBBLE
import org.futo.inputmethod.latin.uix.AUDIO_FOCUS
import org.futo.inputmethod.latin.uix.ENABLE_SOUND
import org.futo.inputmethod.latin.uix.SYSTEM_VOICE_INPUT_PACKAGE
import org.futo.inputmethod.latin.uix.USE_SYSTEM_VOICE_INPUT
import org.futo.inputmethod.latin.uix.LocalNavController
import org.futo.inputmethod.latin.uix.settings.DropDownPicker
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSetting
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Column
import kotlinx.coroutines.launch
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import org.futo.inputmethod.latin.uix.settings.pages.boyboard.BiasList
import org.futo.inputmethod.latin.uix.settings.pages.boyboard.BiasListViewerMenu
import org.futo.inputmethod.latin.uix.theme.Typography
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import org.futo.inputmethod.latin.uix.settings.pages.boyboard.BiasListStore
import org.futo.voiceinput.shared.BoyboardSpeech
import org.futo.inputmethod.latin.uix.settings.pages.boyboard.RecognitionLanguageMenu
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRowIcon
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardToggleRow
import org.futo.inputmethod.latin.uix.settings.useDataStore
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue

/**
 * Boyboard: this page renders through the fork's own row components
 * (uix/settings/boyboard/BoyboardComponents.kt — BoyboardRow /
 * BoyboardToggleRow), not FUTO's SettingItem family. Every row keeps an icon
 * — the engine's mic_fill and the cleanup icon_spellcheck are FUTO drawables;
 * boyboard_swap / boyboard_sound / boyboard_sparkle / boyboard_stop are the
 * fork's — so the text column starts at one consistent x on the page (16 +
 * 32 + 12 dp, against FUTO's 80 dp gutter). Nav rows keep FUTO's trailing
 * ArrowForward, and the backend picker reuses FUTO's DropDownPicker control
 * as-is (Components.kt is never forked; only the row shell is Boyboard's).
 * On an upstream merge, re-express page diffs here — see
 * docs/boyboard-settings-ui.md, merge runbook.
 */

private val visibilityCheckNotSystemVoiceInput = @Composable {
    useDataStoreValue(USE_SYSTEM_VOICE_INPUT) == false
}

/**
 * Boyboard: whether any installed IME exposes a voice-input service — i.e.
 * whether the external-engine dropdown below has anything to offer besides
 * the built-in engine. The dropdown is hidden when there are no external
 * options and none is currently selected, so it never renders as a dead
 * one-entry picker (the common case: no third-party voice IME installed).
 */
@Composable
private fun anyExternalVoiceInputInstalled(): Boolean {
    val context = LocalContext.current
    val imm = context.getSystemService<InputMethodManager>() ?: return false
    return imm.enabledInputMethodList.any { im ->
        (0 until im.subtypeCount).map { im.getSubtypeAt(it) }.any { it.mode.lowercase() == "voice" }
    }
}

private data class VoiceIMEInfo(
    val builtin: Boolean,
    val name: String,
    val packageName: String,
)

@Composable
fun usePackageReadableName(pkg: String): String? {
    val context = LocalContext.current
    return remember(pkg) {
        try {
            context.packageManager.getPackageInfo(pkg, 0)
        } catch(e: Exception) {
            null
        }?.applicationInfo?.let {
            context.packageManager.getApplicationLabel(it).toString()
        }
    }
}

val VoiceInputMenu = UserSettingsMenu(
    title = R.string.voice_input_settings_title,
    navPath = "voiceInput", registerNavPath = true,
    settings = listOf(
        UserSetting(
            name = R.string.voice_input_settings_backend_system,
            searchTagList = listOf(
                R.string.voice_input_settings_disable_builtin_voice_input,
                R.string.voice_input_settings_disable_builtin_voice_input_subtitle
            ),
            // Boyboard: hide the external-engine dropdown when it would have
            // nothing to offer (no installed IME exposes a voice service and
            // none is currently selected). It otherwise renders as a dead
            // one-entry picker. Reappears as soon as an external engine is
            // installed or selected; the built-in engine stays the default.
            visibilityCheck = {
                useDataStoreValue(USE_SYSTEM_VOICE_INPUT) || anyExternalVoiceInputInstalled()
            }
        ) {
            val useExternal = useDataStore(USE_SYSTEM_VOICE_INPUT)
            val externalPkg = useDataStore(SYSTEM_VOICE_INPUT_PACKAGE)

            val context = LocalContext.current
            val res = LocalResources.current
            val options = remember(externalPkg.value) {
                val imm = context.getSystemService<InputMethodManager>()!!
                buildList {
                    add(VoiceIMEInfo(true, "", ""))
                    addAll(imm.enabledInputMethodList.filter { im ->
                        im.packageName == externalPkg.value ||
                            (0 until im.subtypeCount).map { im.getSubtypeAt(it) }
                                .any { it.mode.lowercase() == "voice" }
                    }.map {
                        VoiceIMEInfo(false, it.loadLabel(context.packageManager)?.toString() ?: it.packageName, it.packageName)
                    })
                }
            }

            val currOption = remember(externalPkg.value) {
                if(externalPkg.value == "") options[0] else
                options.find { it.packageName == externalPkg.value }
            }

            BoyboardRow(
                title = stringResource(R.string.voice_input_settings_backend_system),
                icon = { BoyboardRowIcon(R.drawable.boyboard_swap) },
                subcontent = {
                    // FUTO's picker control is reused as-is; only the row
                    // shell around it is Boyboard's.
                    DropDownPicker(
                        options,
                        currOption,
                        {
                            useExternal.setValue(!it.builtin)
                            externalPkg.setValue(it.packageName ?: "")
                        },
                        {
                            if(it.builtin) res.getString(R.string.voice_input_settings_backend_system_internal)
                            else it.name
                        }
                    )
                },
            )

            if(useExternal.value && externalPkg.value.isNotEmpty()) {
                val privacyWhitelist = listOf(
                    "org.futo.voiceinput",
                    "org.futo.voiceinput.dev",
                    "dev.notune.transcribe",
                    "dev.soupslurpr.transcribro"
                )

                if(!privacyWhitelist.contains(externalPkg.value))
                    Tip(stringResource(R.string.voice_input_settings_backend_system_external_warning,
                        currOption?.name ?: externalPkg.value))
            }
        },

        //if(!systemVoiceInput.value) {
        UserSetting(
            name = R.string.voice_input_settings_indication_sounds,
            subtitle = R.string.voice_input_settings_indication_sounds_subtitle,
            visibilityCheck = visibilityCheckNotSystemVoiceInput,
        ) {
            val sound = useDataStore(ENABLE_SOUND)
            BoyboardToggleRow(
                title = stringResource(R.string.voice_input_settings_indication_sounds),
                subtitle = stringResource(R.string.voice_input_settings_indication_sounds_subtitle),
                checked = sound.value,
                icon = { BoyboardRowIcon(R.drawable.boyboard_sound) },
                onChange = { sound.setValue(it) },
            )
        },

        // Boyboard: the STT path historically always took EXCLUSIVE audio focus
        // (media paused for the whole session). AUDIO_FOCUS existed upstream for
        // the whisper path; it now governs SttRecognizer too, surfaced here.
        UserSetting(
            name = R.string.voice_input_settings_pause_media,
            subtitle = R.string.voice_input_settings_pause_media_subtitle,
            visibilityCheck = visibilityCheckNotSystemVoiceInput,
        ) {
            val pauseMedia = useDataStore(AUDIO_FOCUS)
            BoyboardToggleRow(
                title = stringResource(R.string.voice_input_settings_pause_media),
                subtitle = stringResource(R.string.voice_input_settings_pause_media_subtitle),
                checked = pauseMedia.value,
                icon = { BoyboardRowIcon(R.drawable.boyboard_stop) },
                onChange = { pauseMedia.setValue(it) },
            )
        },

        // Boyboard: recognition language (Marmalade #27) with a keyboard-aware
        // twist — Auto-detect, Keyboard language (the subtype locale, passed
        // per session via listen(language=...)), or a pinned language.
        UserSetting(
            name = R.string.voice_input_settings_recognition_language_row,
            subtitle = R.string.voice_input_settings_recognition_language_row_desc,
            visibilityCheck = visibilityCheckNotSystemVoiceInput,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.voice_input_settings_recognition_language_row),
                subtitle = stringResource(R.string.voice_input_settings_recognition_language_row_desc),
                icon = { BoyboardRowIcon(R.drawable.icon_spellcheck) },
                onClick = { navController?.navigate(RecognitionLanguageMenu.navPath) },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        UserSetting(
            name = R.string.voice_input_settings_animate_bubble,
            subtitle = R.string.voice_input_settings_animate_bubble_subtitle,
            visibilityCheck = visibilityCheckNotSystemVoiceInput,
        ) {
            val animate = useDataStore(ANIMATE_BUBBLE)
            BoyboardToggleRow(
                title = stringResource(R.string.voice_input_settings_animate_bubble),
                subtitle = stringResource(R.string.voice_input_settings_animate_bubble_subtitle),
                checked = animate.value,
                icon = { BoyboardRowIcon(R.drawable.boyboard_sparkle) },
                onChange = { animate.setValue(it) },
            )
        },

        // Boyboard: the embedded Marmalade engine's settings, in FUTO's own
        // sub-page shape — the same pattern this page used for its whisper-era
        // "Models" item and Keyboard settings uses for Size/More keys: a nav
        // row (icon + title + subtitle + arrow) opening a dedicated
        // UserSettingsMenu page. The one-line description lives on the nav row
        // (FUTO puts nav-item descriptions there), not under an in-page header.
        // These replace the whisper-era toggles that used to sit here (personal
        // dictionary, Bluetooth mic, audio focus, symbol suppression, long-form,
        // VAD autostop, verbose progress) — keys that only ever fed the whisper
        // decoder/recorder, which SttRecognizer no longer uses, verified dead
        // before removal. The two toggles above are still live (indication
        // sounds: VoiceInputActionWindow; animations: RecognizerView's bubble).
        UserSetting(
            name = R.string.voice_input_settings_engine_title,
            subtitle = R.string.voice_input_settings_engine_desc,
            visibilityCheck = visibilityCheckNotSystemVoiceInput,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.voice_input_settings_engine_title),
                subtitle = stringResource(R.string.voice_input_settings_engine_desc),
                icon = { BoyboardRowIcon(R.drawable.mic_fill) },
                onClick = { navController?.navigate(BoyboardSpeechEngineMenu.navPath) },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        // Boyboard: Marmalade's end-of-speech modes for the voice keyboard
        // (Tap to stop / Smart Turn / pause / end word) plus the pause length.
        UserSetting(
            name = R.string.voice_input_settings_end_title,
            subtitle = R.string.voice_input_settings_end_desc,
            visibilityCheck = visibilityCheckNotSystemVoiceInput,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.voice_input_settings_end_title),
                subtitle = stringResource(R.string.voice_input_settings_end_desc),
                icon = { BoyboardRowIcon(R.drawable.boyboard_stop) },
                onClick = { navController?.navigate(BoyboardEndOfSpeechMenu.navPath) },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },

        // Boyboard: personal-word biasing — the sticky BiasList nudges the
        // recognizer toward the words you type most. Opt-in, off by default.
        UserSetting(
            name = R.string.voice_input_settings_bias_title,
            subtitle = R.string.voice_input_settings_bias_desc,
            visibilityCheck = visibilityCheckNotSystemVoiceInput,
        ) {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val navController = LocalNavController.current
            var engineId by remember { mutableStateOf<String?>(null) }
            var enabled by remember { mutableStateOf(false) }
            var entryCount by remember { mutableStateOf(0) }
            var syncing by remember { mutableStateOf(false) }

            // Load the state off the UI thread; reload whenever it changes.
            LaunchedEffect(enabled, syncing) {
                withContext(Dispatchers.IO) {
                    val id = BoyboardSpeech.activeEngineIdBlocking()
                    val on = BiasListStore.isEnabledSuspend(context, id)
                    val count = if (on) BiasListStore.entryCount(context, id) else 0
                    engineId = id
                    enabled = on
                    entryCount = count
                }
            }

            BoyboardToggleRow(
                title = stringResource(R.string.voice_input_settings_bias_enable),
                subtitle = stringResource(R.string.voice_input_settings_bias_enable_desc),
                checked = enabled,
            ) { on ->
                if (syncing) return@BoyboardToggleRow
                syncing = true
                scope.launch {
                    withContext(Dispatchers.IO) {
                        val id = engineId ?: BoyboardSpeech.activeEngineIdBlocking()
                        BiasListStore.setEnabled(context, id, on)
                        if (on) BiasListStore.syncFromTypingHistory(context, id)
                    }
                    syncing = false
                    enabled = on
                }
            }
            if (enabled) {
                // Cap editor: how many of the sticky entries each dictation biases.
                var pickingCap by remember { mutableStateOf(false) }
                var cap by remember { mutableStateOf(BiasList.DEFAULT_CAP) }
                LaunchedEffect(enabled) {
                    cap = withContext(Dispatchers.IO) { BiasListStore.getCapSuspend(context) }
                }
                BoyboardRow(
                    title = if (syncing) {
                        stringResource(R.string.voice_input_settings_bias_syncing)
                    } else {
                        stringResource(R.string.voice_input_settings_bias_list, entryCount)
                    },
                    subtitle = stringResource(R.string.voice_input_settings_bias_list_desc),
                    onClick = { navController?.navigate(BiasListViewerMenu.navPath) },
                )
                BoyboardRow(
                    title = stringResource(R.string.voice_input_settings_bias_cap, cap),
                    subtitle = stringResource(R.string.voice_input_settings_bias_cap_desc),
                    onClick = { pickingCap = true },
                )
                BoyboardRow(
                    title = stringResource(R.string.voice_input_settings_bias_refresh),
                    subtitle = stringResource(R.string.voice_input_settings_bias_refresh_desc),
                    onClick = {
                        if (syncing) return@BoyboardRow
                        syncing = true
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                BiasListStore.syncFromTypingHistory(
                                    context,
                                    engineId ?: BoyboardSpeech.activeEngineIdBlocking(),
                                )
                            }
                            syncing = false
                        }
                    },
                )
                if (pickingCap) {
                    AlertDialog(
                        onDismissRequest = { pickingCap = false },
                        title = { Text(stringResource(R.string.voice_input_settings_bias_cap, cap)) },
                        text = {
                            Column {
                                for (option in intArrayOf(10, 15, 25, 40, 60, 100)) {
                                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = option == cap,
                                role = Role.RadioButton,
                                onClick = {
                                    pickingCap = false
                                    if (option != cap) {
                                        cap = option
                                        scope.launch {
                                            withContext(Dispatchers.IO) { BiasListStore.setCap(context, option) }
                                        }
                                    }
                                },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = option == cap, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Text(stringResource(R.string.voice_input_settings_bias_cap_option, option), style = Typography.Body.Medium)
                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { pickingCap = false }) {
                                Text(stringResource(R.string.voice_input_settings_cancel))
                            }
                        },
                    )
                }
            }
        },

        // Boyboard: Marmalade's :textproc cleanup switches (fillers, voice
        // commands, punctuation words, digits, capitalization).
        UserSetting(
            name = R.string.voice_input_settings_cleanup_title,
            subtitle = R.string.voice_input_settings_cleanup_desc,
            visibilityCheck = visibilityCheckNotSystemVoiceInput,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.voice_input_settings_cleanup_title),
                subtitle = stringResource(R.string.voice_input_settings_cleanup_desc),
                icon = { BoyboardRowIcon(R.drawable.icon_spellcheck) },
                onClick = { navController?.navigate(BoyboardCleanupMenu.navPath) },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
        //}
    )
)