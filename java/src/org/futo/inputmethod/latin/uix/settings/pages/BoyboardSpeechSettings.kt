package org.futo.inputmethod.latin.uix.settings.pages

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.marmalade.stt.data.SpeechPrefs
import app.marmalade.stt.speech.EndOfDictation
import app.marmalade.stt.speech.EndWords
import app.marmalade.stt.speech.Patience
import app.marmalade.stt.speech.SessionOptions
import app.marmalade.stt.textproc.TextProcConfig
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.ArrowForward
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.LocalNavController
import org.futo.inputmethod.latin.uix.USE_SYSTEM_VOICE_INPUT
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRowIcon
import org.futo.inputmethod.latin.uix.settings.pages.boyboard.BoyboardReplacementDictionaryMenu
import org.futo.inputmethod.latin.uix.settings.pages.boyboard.BoyboardSnippetsMenu
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardSliderRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardToggleRow
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.theme.Typography
import org.futo.voiceinput.shared.BoyboardSpeech
import kotlin.math.roundToInt

/**
 * Boyboard — the Marmalade-backed dictation settings: End of speech and Text
 * cleanup, as FUTO's own sub-page pattern (Phase 2d extended, then moved off
 * the Voice input page's body).
 *
 * FUTO's pattern for a settings group that needs its own space is a
 * navigation row (icon + title + subtitle + arrow) opening a dedicated
 * UserSettingsMenu page — the shape the stock Voice input page used for its
 * whisper-era "Models" item, and Keyboard settings uses for Size/More keys.
 * The "End of speech" and "Text cleanup" rows on the Voice input page open
 * these two pages; the one-line descriptions live on those rows (FUTO puts
 * nav-item descriptions there), not under in-page headers.
 *
 * Both pages bind directly to the embedded engine's settings stores
 * ([BoyboardSpeech.settings] / [BoyboardSpeech.textProcSettings], the same
 * DataStore-backed stores SpeechEngineManager and the text pipelines read), so
 * a change here takes effect on the next dictation — no FUTO-side mirror of the
 * values. The rows are Boyboard's own compact components (BoyboardRow /
 * BoyboardToggleRow / BoyboardSliderRow, uix/settings/boyboard) — FUTO's
 * SettingItem reserves an 80 dp icon gutter these pages don't need; see
 * docs/boyboard-settings-ui.md for the decision record. Bindings unchanged.
 *
 * End of speech exposes the voice-keyboard end modes only
 * ([SpeechPrefs.KEYBOARD_ENDS]); Marmalade's "Other apps" choice belongs to
 * the RecognitionService, which this fork does not ship. The pause length is
 * always shown — it segments utterances in every mode (and is the Smart Turn
 * fallback). Patience and the end words appear only while the chosen mode
 * uses them, mirroring Marmalade's conditional rows; the mode-gated rows carry
 * a visibilityCheck so the settings search marks them "exists but disabled"
 * instead of showing rows that don't apply (FUTO's NumberRowSettingMenu does
 * the same).
 *
 * Text cleanup is Marmalade's `:textproc` switch group. The English-only
 * rules (fillers, voice commands, punctuation words, digits) are greyed out
 * with an "English only" note when the cleanup language is not English, and
 * Punctuation words stays subordinate to Voice commands (DataStoreTextProc
 * Settings reads it as commands && stored). The replacement dictionary and
 * snippet editors are separate screens and are not ported.
 */

// ---------------------------------------------------------------- End of speech

/**
 * Settings → Voice input → End of speech. Registered in SettingsMenus, so it
 * gets its own nav route (title bar + back arrow) and its rows are searchable.
 *
 * The visibilityCheck mirrors the gate on the nav row (hidden while an
 * external voice engine is selected); it only affects the settings search,
 * which skips menus whose check fails. Inlined rather than shared with
 * VoiceInput.kt's val: a cross-file reference at construction time would
 * create a top-level class-initializer cycle (VoiceInputMenu needs this
 * menu's navPath and vice versa), which can NPE depending on which file
 * initializes first.
 */
val BoyboardEndOfSpeechMenu = UserSettingsMenu(
    title = R.string.voice_input_settings_end_title,
    navPath = "boyboardEndOfSpeech",
    registerNavPath = true,
    visibilityCheck = { useDataStoreValue(USE_SYSTEM_VOICE_INPUT) == false },
    settings = listOf(
        UserSetting(
            name = R.string.voice_input_settings_end_row,
        ) {
            BoyboardEndModeRow()
        },
        UserSetting(
            name = R.string.voice_input_settings_pause_length,
        ) {
            BoyboardPauseLengthRow()
        },
        // Smart Turn patience only while the keyboard actually uses Smart Turn.
        UserSetting(
            name = R.string.voice_input_settings_patience,
            visibilityCheck = {
                BoyboardSpeech.isInitialized() &&
                    keyboardEndMode() == EndOfDictation.SMART_TURN
            },
        ) {
            BoyboardPatienceRow()
        },
        // End words only while the keyboard ends on an end word.
        UserSetting(
            name = R.string.voice_input_settings_end_words,
            visibilityCheck = {
                BoyboardSpeech.isInitialized() &&
                    keyboardEndMode() == EndOfDictation.END_WORD
            },
        ) {
            BoyboardEndWordsRow()
        },
    )
)

/** The keyboard end mode, or null before init / until prefs load. */
@Composable
private fun keyboardEndMode(): EndOfDictation? {
    val prefs by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    return prefs?.keyboardEnd
}

/** The "End dictation" row: the current mode as its subtitle; opens the picker. */
@Composable
private fun BoyboardEndModeRow() {
    // init() runs from the Application class; render nothing in edge cases
    // (e.g. a provider crash) rather than touch the lateinit graph.
    if (!BoyboardSpeech.isInitialized()) return
    // The prefs Flow emits shortly after DataStore reads; render nothing until
    // it does rather than briefly show defaults.
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val prefs = prefsState ?: return
    val scope = rememberCoroutineScope()

    var choosingEnd by rememberSaveable { mutableStateOf(false) }
    BoyboardRow(
        title = stringResource(R.string.voice_input_settings_end_row),
        subtitle = stringResource(prefs.keyboardEnd.labelRes()),
        onClick = { choosingEnd = true },
    )
    if (choosingEnd) {
        BoyboardChoiceDialog(
            title = stringResource(R.string.voice_input_settings_end_title),
            choices = SpeechPrefs.KEYBOARD_ENDS,
            selected = prefs.keyboardEnd,
            label = { stringResource(it.labelRes()) },
            description = { stringResource(it.descriptionRes()) },
            onSelect = {
                scope.launch { BoyboardSpeech.settings.setKeyboardEnd(it) }
                choosingEnd = false
            },
            onDismiss = { choosingEnd = false },
        )
    }
}

/**
 * Pause length: how long a pause must be to end a sentence. The drag-local
 * value and save-on-release live in [BoyboardSliderRow]; 0.1 s stops between
 * the ends of the range (0.3 … 1.5).
 */
@Composable
private fun BoyboardPauseLengthRow() {
    if (!BoyboardSpeech.isInitialized()) return
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val prefs = prefsState ?: return
    val scope = rememberCoroutineScope()
    BoyboardSliderRow(
        title = stringResource(R.string.voice_input_settings_pause_length),
        description = stringResource(R.string.voice_input_settings_pause_length_desc),
        valueRange = SessionOptions.MIN_SILENCE_RANGE_START..SessionOptions.MIN_SILENCE_RANGE_END,
        steps = ((SessionOptions.MIN_SILENCE_RANGE_END - SessionOptions.MIN_SILENCE_RANGE_START) * 10f)
            .roundToInt() - 1,
        initialValue = prefs.minSilenceSeconds,
        valueText = { shown ->
            stringResource(R.string.voice_input_settings_pause_value, (shown * 10f).roundToInt() / 10f)
        },
        onFinished = { value -> scope.launch { BoyboardSpeech.settings.setMinSilenceSeconds(value) } },
    )
}

@Composable
private fun BoyboardPatienceRow() {
    if (!BoyboardSpeech.isInitialized()) return
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val prefs = prefsState ?: return
    // The menu's visibilityCheck already hides this row for other modes; the
    // guard keeps it correct if the mode changes while the page is open.
    if (prefs.keyboardEnd != EndOfDictation.SMART_TURN) return
    val scope = rememberCoroutineScope()
    var choosingPatience by rememberSaveable { mutableStateOf(false) }
    BoyboardRow(
        title = stringResource(R.string.voice_input_settings_patience),
        subtitle = stringResource(prefs.patience.descriptionRes()),
        onClick = { choosingPatience = true },
    )
    if (choosingPatience) {
        BoyboardChoiceDialog(
            title = stringResource(R.string.voice_input_settings_patience),
            choices = Patience.entries.toList(),
            selected = prefs.patience,
            label = { stringResource(it.labelRes()) },
            description = { stringResource(it.descriptionRes()) },
            onSelect = {
                scope.launch { BoyboardSpeech.settings.setPatience(it) }
                choosingPatience = false
            },
            onDismiss = { choosingPatience = false },
        )
    }
}

@Composable
private fun BoyboardEndWordsRow() {
    if (!BoyboardSpeech.isInitialized()) return
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val prefs = prefsState ?: return
    if (prefs.keyboardEnd != EndOfDictation.END_WORD) return
    val scope = rememberCoroutineScope()
    BoyboardEndWordsField(
        words = prefs.endWords,
        onSave = { text -> scope.launch { BoyboardSpeech.settings.setEndWords(EndWords.parse(text)) } },
    )
}

@StringRes
private fun EndOfDictation.labelRes(): Int = when (this) {
    EndOfDictation.TAP_STOP -> R.string.voice_input_settings_end_tap
    EndOfDictation.SMART_TURN -> R.string.voice_input_settings_end_smart_turn
    EndOfDictation.PAUSE -> R.string.voice_input_settings_end_pause
    EndOfDictation.END_WORD -> R.string.voice_input_settings_end_word
}

@StringRes
private fun EndOfDictation.descriptionRes(): Int = when (this) {
    EndOfDictation.TAP_STOP -> R.string.voice_input_settings_end_tap_desc
    EndOfDictation.SMART_TURN -> R.string.voice_input_settings_end_smart_turn_desc
    EndOfDictation.PAUSE -> R.string.voice_input_settings_end_pause_desc
    EndOfDictation.END_WORD -> R.string.voice_input_settings_end_word_desc
}

@StringRes
private fun Patience.labelRes(): Int = when (this) {
    Patience.QUICK -> R.string.voice_input_settings_patience_quick
    Patience.NORMAL -> R.string.voice_input_settings_patience_normal
    Patience.RELAXED -> R.string.voice_input_settings_patience_relaxed
}

@StringRes
private fun Patience.descriptionRes(): Int = when (this) {
    Patience.QUICK -> R.string.voice_input_settings_patience_quick_desc
    Patience.NORMAL -> R.string.voice_input_settings_patience_normal_desc
    Patience.RELAXED -> R.string.voice_input_settings_patience_relaxed_desc
}

/**
 * The end words, comma-separated. Saved on focus loss or the keyboard's Done;
 * with nothing usable typed the stored words come back (the setting is never
 * empty).
 */
@Composable
private fun BoyboardEndWordsField(words: List<String>, onSave: (String) -> Unit) {
    val stored = EndWords.format(words)
    var text by remember(stored) { mutableStateOf(stored) }
    val focus = LocalFocusManager.current
    fun save() {
        when {
            text == stored -> {}
            EndWords.parse(text).isEmpty() -> text = stored
            else -> onSave(text)
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = {
            Text(stringResource(R.string.voice_input_settings_end_words), style = Typography.SmallMl)
        },
        supportingText = {
            Text(
                stringResource(R.string.voice_input_settings_end_words_hint),
                style = Typography.SmallMl,
            )
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
            .onFocusChanged { if (!it.isFocused) save() },
    )
}

// ---------------------------------------------------------------- Text cleanup

/**
 * Settings → Voice input → Text cleanup. Same sub-page shape as
 * [BoyboardEndOfSpeechMenu], same search gating note.
 */
val BoyboardCleanupMenu = UserSettingsMenu(
    title = R.string.voice_input_settings_cleanup_title,
    navPath = "boyboardCleanup",
    registerNavPath = true,
    visibilityCheck = { useDataStoreValue(USE_SYSTEM_VOICE_INPUT) == false },
    settings = listOf(
        UserSetting(
            name = R.string.voice_input_settings_cleanup_fillers,
        ) {
            BoyboardCleanupSwitch(
                titleRes = R.string.voice_input_settings_cleanup_fillers,
                descRes = R.string.voice_input_settings_cleanup_fillers_desc,
                checkedOf = { it.removeFillers },
                setTo = { on -> BoyboardSpeech.textProcSettings.setRemoveFillers(on) },
            )
        },
        UserSetting(
            name = R.string.voice_input_settings_cleanup_commands,
        ) {
            BoyboardCleanupSwitch(
                titleRes = R.string.voice_input_settings_cleanup_commands,
                descRes = R.string.voice_input_settings_cleanup_commands_desc,
                checkedOf = { it.spokenCommands },
                setTo = { on -> BoyboardSpeech.textProcSettings.setSpokenCommands(on) },
            )
        },
        // Punctuation words belong to Voice commands: greyed out while it is
        // off (the store reads them as commands && stored).
        UserSetting(
            name = R.string.voice_input_settings_cleanup_punctuation,
        ) {
            BoyboardCleanupSwitch(
                titleRes = R.string.voice_input_settings_cleanup_punctuation,
                descRes = R.string.voice_input_settings_cleanup_punctuation_desc,
                extraEnabled = { it.spokenCommands },
                checkedOf = { it.spokenPunctuation },
                setTo = { on -> BoyboardSpeech.textProcSettings.setSpokenPunctuation(on) },
            )
        },
        UserSetting(
            name = R.string.voice_input_settings_cleanup_itn,
        ) {
            BoyboardCleanupSwitch(
                titleRes = R.string.voice_input_settings_cleanup_itn,
                descRes = R.string.voice_input_settings_cleanup_itn_desc,
                checkedOf = { it.numbersAsDigits },
                setTo = { on -> BoyboardSpeech.textProcSettings.setNumbersAsDigits(on) },
            )
        },
        UserSetting(
            name = R.string.voice_input_settings_cleanup_capitalize,
        ) {
            BoyboardCleanupSwitch(
                titleRes = R.string.voice_input_settings_cleanup_capitalize,
                descRes = R.string.voice_input_settings_cleanup_capitalize_desc,
                englishOnly = false,
                checkedOf = { it.capitalizeSentences },
                setTo = { on -> BoyboardSpeech.textProcSettings.setCapitalizeSentences(on) },
            )
        },
        // Boyboard: the dictionary and snippet editors (ported from Marmalade;
        // the toggles above gate them at recognition time, these manage the
        // entries). Nav rows like VoiceInput.kt's — the same inline
        // visibilityCheck, for the same class-init cycle reason.
        UserSetting(
            name = R.string.voice_input_settings_cleanup_dictionary,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.voice_input_settings_cleanup_dictionary),
                subtitle = stringResource(R.string.voice_input_settings_cleanup_dictionary_desc),
                icon = { BoyboardRowIcon(R.drawable.icon_spellcheck) },
                onClick = { navController?.navigate(BoyboardReplacementDictionaryMenu.navPath) },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
        UserSetting(
            name = R.string.voice_input_settings_cleanup_snippets,
        ) {
            val navController = LocalNavController.current
            BoyboardRow(
                title = stringResource(R.string.voice_input_settings_cleanup_snippets),
                subtitle = stringResource(R.string.voice_input_settings_cleanup_snippets_desc),
                icon = { BoyboardRowIcon(R.drawable.icon_spellcheck) },
                onClick = { navController?.navigate(BoyboardSnippetsMenu.navPath) },
            ) {
                Icon(Icons.Default.ArrowForward, contentDescription = null)
            }
        },
    )
)

/**
 * One cleanup switch as a Boyboard toggle row, bound to the :textproc config
 * Flow. English-only rules are greyed out with an "English only" note while
 * the cleanup language is not English; [extraEnabled] adds a further
 * dependency (Punctuation words needs Voice commands). Capitalize is not
 * English-gated ([englishOnly] = false).
 */
@Composable
private fun BoyboardCleanupSwitch(
    @StringRes titleRes: Int,
    @StringRes descRes: Int,
    englishOnly: Boolean = true,
    extraEnabled: (TextProcConfig) -> Boolean = { true },
    checkedOf: (TextProcConfig) -> Boolean,
    setTo: suspend (Boolean) -> Unit,
) {
    if (!BoyboardSpeech.isInitialized()) return
    val configState by BoyboardSpeech.textProcSettings.config.collectAsState(initial = null)
    val config = configState ?: return
    val english = config.isEnglish
    val scope = rememberCoroutineScope()
    BoyboardToggleRow(
        title = stringResource(titleRes),
        subtitle = if (!englishOnly || english) stringResource(descRes)
            else stringResource(R.string.voice_input_settings_cleanup_english_only),
        checked = checkedOf(config),
        enabled = (!englishOnly || english) && extraEnabled(config),
    ) { on -> scope.launch { setTo(on) } }
}

// ---------------------------------------------------------------- Shared bits

/** Single choice with a description under each option; tapping one saves and closes. */
@Composable
private fun <T> BoyboardChoiceDialog(
    title: String,
    choices: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    description: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .selectableGroup()
                    .verticalScroll(rememberScrollState()),
            ) {
                for (choice in choices) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = choice == selected,
                                role = Role.RadioButton,
                                onClick = { onSelect(choice) },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == selected, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(label(choice), style = Typography.Body.Medium)
                            Text(
                                description(choice),
                                style = Typography.SmallMl,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.voice_input_settings_cancel))
            }
        },
    )
}