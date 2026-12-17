package org.futo.inputmethod.latin.uix.settings.pages

import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.core.content.getSystemService
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.ANIMATE_BUBBLE
import org.futo.inputmethod.latin.uix.ENABLE_SOUND
import org.futo.inputmethod.latin.uix.SYSTEM_VOICE_INPUT_PACKAGE
import org.futo.inputmethod.latin.uix.USE_SYSTEM_VOICE_INPUT
import org.futo.inputmethod.latin.uix.settings.DropDownPickerSettingItem
import org.futo.inputmethod.latin.uix.settings.NavigationItemStyle
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.useDataStore
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.settings.userSettingNavigationItem
import org.futo.inputmethod.latin.uix.settings.userSettingToggleDataStore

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


            DropDownPickerSettingItem(
                stringResource(R.string.voice_input_settings_backend_system),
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
        userSettingToggleDataStore(
            title = R.string.voice_input_settings_indication_sounds,
            subtitle = R.string.voice_input_settings_indication_sounds_subtitle,
            setting = ENABLE_SOUND
        ).copy(visibilityCheck = visibilityCheckNotSystemVoiceInput),

        userSettingToggleDataStore(
            title = R.string.voice_input_settings_animate_bubble,
            subtitle = R.string.voice_input_settings_animate_bubble_subtitle,
            setting = ANIMATE_BUBBLE
        ).copy(visibilityCheck = visibilityCheckNotSystemVoiceInput),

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
        userSettingNavigationItem(
            title = R.string.voice_input_settings_engine_title,
            subtitle = R.string.voice_input_settings_engine_desc,
            style = NavigationItemStyle.Misc,
            navigateTo = BoyboardSpeechEngineMenu.navPath,
            icon = R.drawable.mic_fill
        ).copy(visibilityCheck = visibilityCheckNotSystemVoiceInput),

        // Boyboard: Marmalade's end-of-speech modes for the voice keyboard
        // (Tap to stop / Smart Turn / pause / end word) plus the pause length.
        userSettingNavigationItem(
            title = R.string.voice_input_settings_end_title,
            subtitle = R.string.voice_input_settings_end_desc,
            style = NavigationItemStyle.Misc,
            navigateTo = BoyboardEndOfSpeechMenu.navPath,
        ).copy(visibilityCheck = visibilityCheckNotSystemVoiceInput),

        // Boyboard: Marmalade's :textproc cleanup switches (fillers, voice
        // commands, punctuation words, digits, capitalization).
        userSettingNavigationItem(
            title = R.string.voice_input_settings_cleanup_title,
            subtitle = R.string.voice_input_settings_cleanup_desc,
            style = NavigationItemStyle.Misc,
            navigateTo = BoyboardCleanupMenu.navPath,
        ).copy(visibilityCheck = visibilityCheckNotSystemVoiceInput),
        //}
    )
)