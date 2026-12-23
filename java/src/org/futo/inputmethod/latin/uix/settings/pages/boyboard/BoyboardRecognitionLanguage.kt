package org.futo.inputmethod.latin.uix.settings.pages.boyboard

/**
 * Boyboard: recognition language (#2 of the approved settings work order).
 *
 * Marmalade's setting rides unchanged (SpeechPrefs.recognitionLanguage via
 * BoyboardSpeech.settings.setRecognitionLanguage); what Boyboard adds is where
 * the language comes from. Three modes, all served by existing :stt-core code
 * — no engine-layer changes:
 *
 *  - Auto-detect       — recognitionLanguage stays AUTO, sessions pass no
 *                        language; the engine detects (or falls back per
 *                        SpeechPrefs.languageFor).
 *  - Keyboard language — recognitionLanguage stays AUTO; SttRecognizer passes
 *                        the IME's current subtype locale to
 *                        SpeechEngineManager.listen(language=…). Upstream built
 *                        that exact per-request path for other apps' requests
 *                        (forRequestLanguage + LanguageRoute: the stored choice
 *                        stays untouched and the engine is routed/rebuilt for
 *                        the session); we just feed it the keyboard's subtype.
 *  - Specific locale   — a pinned ISO 639 code stored in recognitionLanguage
 *                        (the same key upstream uses); sessions pass no
 *                        language and the pin flows through languageFor().
 *
 * The keyboard-language flag is FUTO-side (RECOGNITION_LANGUAGE_KEYBOARD in
 * uix/Settings.kt), not part of the Marmalade store: keeping
 * recognitionLanguage == AUTO whenever it is on means an upstream merge can
 * never collide with it. voiceinput-shared cannot see app settings, so the
 * flag crosses that boundary as a closure (RecognizerViewSettings.
 * keyboardLocale) built in VoiceInputAction.
 *
 * The pin list is EngineLanguages.userChoices() — every language some
 * user-visible engine can hear, the same list upstream's dialog offers —
 * displayed with the keyboard's own locale naming (Subtypes).
 *
 * The screen is a registered UserSettingsMenu (SettingsNavigator): the menu
 * supplies the title bar, back arrow and ScrollableList; the composable below
 * renders rows only. Radio state renders in BoyboardRow's trailing content
 * slot (the pattern BoyboardChoiceDialog uses inside AlertDialogs).
 */

import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.marmalade.stt.data.SpeechPrefs
import app.marmalade.stt.install.EngineLanguages
import java.util.Locale
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.Subtypes
import org.futo.inputmethod.latin.uix.RECOGNITION_LANGUAGE_KEYBOARD
import org.futo.inputmethod.latin.uix.USE_SYSTEM_VOICE_INPUT
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.useDataStore
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.voiceinput.shared.BoyboardSpeech

/** The effective mode derived from the two store values (see the file comment). */
private fun recognitionMode(pinned: String, keyboardFlag: Boolean): String = when {
    pinned != SpeechPrefs.AUTO -> pinned
    keyboardFlag -> "keyboard"
    else -> "auto"
}

val RecognitionLanguageMenu = UserSettingsMenu(
    title = R.string.voice_input_settings_recognition_language_title,
    navPath = "boyboardRecognitionLanguage",
    registerNavPath = true,
    visibilityCheck = { useDataStoreValue(USE_SYSTEM_VOICE_INPUT) == false },
    settings = listOf(
        userSettingDecorationOnly {
            BoyboardRecognitionLanguageContent()
        },
    ),
)

@Composable
private fun BoyboardRecognitionLanguageContent() {
    val scope = rememberCoroutineScope()

    if (!BoyboardSpeech.isInitialized()) {
        Tip(stringResource(R.string.typing_history_loading))
        return
    }
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val prefs = prefsState
    if (prefs == null) {
        Tip(stringResource(R.string.typing_history_loading))
        return
    }
    val keyboardFlag = useDataStore(RECOGNITION_LANGUAGE_KEYBOARD)

    val mode = recognitionMode(prefs.recognitionLanguage, keyboardFlag.value)
    val choices = EngineLanguages.userChoices()
    val displayLocale = LocalResources.current.configuration.locales[0]

    fun pickPin(code: String) {
        keyboardFlag.setValue(false)
        scope.launch { BoyboardSpeech.settings.setRecognitionLanguage(code) }
    }

    Tip(stringResource(R.string.voice_input_settings_recognition_language_help))

    BoyboardRow(
        title = stringResource(R.string.voice_input_settings_recognition_language_auto),
        subtitle = stringResource(R.string.voice_input_settings_recognition_language_auto_desc),
        onClick = {
            keyboardFlag.setValue(false)
            scope.launch { BoyboardSpeech.settings.setRecognitionLanguage(SpeechPrefs.AUTO) }
        },
        content = { RadioButton(selected = mode == "auto", onClick = null) },
    )
    BoyboardRow(
        title = stringResource(R.string.voice_input_settings_recognition_language_keyboard),
        subtitle = stringResource(R.string.voice_input_settings_recognition_language_keyboard_desc),
        onClick = {
            keyboardFlag.setValue(true)
            scope.launch { BoyboardSpeech.settings.setRecognitionLanguage(SpeechPrefs.AUTO) }
        },
        content = { RadioButton(selected = mode == "keyboard", onClick = null) },
    )

    Tip(stringResource(R.string.voice_input_settings_recognition_language_specific_desc))

    for (code in choices) {
        val locale = Locale(code)
        BoyboardRow(
            title = Subtypes.getLocaleDisplayName(locale, displayLocale),
            subtitle = code,
            onClick = { pickPin(code) },
            content = { RadioButton(selected = mode == code, onClick = null) },
        )
    }
}
