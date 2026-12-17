package org.futo.inputmethod.latin.uix.settings.pages

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.settings.SettingItem
import org.futo.inputmethod.latin.uix.settings.SettingToggleRaw
import org.futo.inputmethod.latin.uix.theme.Typography
import org.futo.voiceinput.shared.BoyboardSpeech
import kotlin.math.roundToInt

/**
 * Boyboard — the Marmalade-backed dictation settings: End of speech and Text
 * cleanup, integrated into FUTO's Voice Input settings page.
 *
 * Both sections bind directly to the embedded engine's settings stores
 * ([BoyboardSpeech.settings] / [BoyboardSpeech.textProcSettings], the same
 * DataStore-backed stores SpeechEngineManager and the text pipelines read), so
 * a change here takes effect on the next dictation — no FUTO-side mirror of the
 * values. The rows are FUTO's own settings components (SettingItem /
 * SettingToggleRaw) so the sections read like the rest of the settings and
 * inherit the framework's styling; only the bindings are Boyboard-specific.
 *
 * End of speech exposes the voice-keyboard end modes only
 * ([SpeechPrefs.KEYBOARD_ENDS]); Marmalade's "Other apps" choice belongs to
 * the RecognitionService, which this fork does not ship. The pause length is
 * always shown — it segments utterances in every mode (and is the Smart Turn
 * fallback). Patience and the end words appear only while the chosen mode
 * uses them, mirroring Marmalade's conditional rows.
 *
 * Text cleanup is Marmalade's `:textproc` switch group. The English-only
 * rules (fillers, voice commands, punctuation words, digits) are greyed out
 * with an "English only" note when the cleanup language is not English, and
 * Punctuation words stays subordinate to Voice commands (DataStoreTextProc
 * Settings reads it as commands && stored). The replacement dictionary and
 * snippet editors are separate screens and are not ported.
 */

// ---------------------------------------------------------------- End of speech

@Composable
fun BoyboardEndOfSpeechSection() {
    // init() runs from the Application class; render nothing in edge cases
    // (e.g. a provider crash) rather than touch the lateinit graph.
    if (!BoyboardSpeech.isInitialized()) return
    // The prefs Flow emits shortly after DataStore reads; render nothing until
    // it does rather than briefly show defaults.
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val prefs = prefsState ?: return
    val scope = rememberCoroutineScope()

    Column {
        // Section header: FUTO's in-page header pattern (Heading.Medium inset
        // 16dp), then the rows as native SettingItems, full-width like the rest
        // of the page.
        Text(
            stringResource(R.string.voice_input_settings_end_title),
            style = Typography.Heading.Medium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
        )
        Text(
            stringResource(R.string.voice_input_settings_end_desc),
            style = Typography.SmallMl,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
        )

        var choosingEnd by rememberSaveable { mutableStateOf(false) }
        BoyboardSettingRow(
            label = stringResource(R.string.voice_input_settings_end_row),
            supporting = stringResource(prefs.keyboardEnd.labelRes()),
        ) { choosingEnd = true }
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

        BoyboardPauseSlider(
            seconds = prefs.minSilenceSeconds,
            onFinished = { value -> scope.launch { BoyboardSpeech.settings.setMinSilenceSeconds(value) } },
        )

        // Smart Turn patience only while the keyboard actually uses Smart Turn.
        if (prefs.keyboardEnd == EndOfDictation.SMART_TURN) {
            var choosingPatience by rememberSaveable { mutableStateOf(false) }
            BoyboardSettingRow(
                label = stringResource(R.string.voice_input_settings_patience),
                supporting = stringResource(prefs.patience.descriptionRes()),
            ) { choosingPatience = true }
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

        // End words only while the keyboard ends on an end word.
        if (prefs.keyboardEnd == EndOfDictation.END_WORD) {
            BoyboardEndWordsField(
                words = prefs.endWords,
                onSave = { text -> scope.launch { BoyboardSpeech.settings.setEndWords(EndWords.parse(text)) } },
            )
        }
    }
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
 * Pause length: how long a pause must be to end a sentence. The dragged value
 * is kept locally and saved when the user lets go, so a drag saves once and
 * someone who never moves it keeps the stored/default value. Styled with
 * FUTO's type scale so it sits with the native rows above and below it.
 */
@Composable
private fun BoyboardPauseSlider(seconds: Float, onFinished: (Float) -> Unit) {
    var dragged by remember(seconds) { mutableFloatStateOf(seconds) }
    val shown = (dragged * 10f).roundToInt() / 10f
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.voice_input_settings_pause_length),
                style = Typography.Heading.RegularMl,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.voice_input_settings_pause_value, shown),
                style = Typography.SmallMl,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = dragged,
            onValueChange = { dragged = it },
            onValueChangeFinished = { onFinished(dragged) },
            valueRange = SessionOptions.MIN_SILENCE_RANGE_START..SessionOptions.MIN_SILENCE_RANGE_END,
            // 0.1 s stops between the ends of the range (0.3 … 1.5).
            steps = ((SessionOptions.MIN_SILENCE_RANGE_END - SessionOptions.MIN_SILENCE_RANGE_START) * 10f)
                .roundToInt() - 1,
        )
        Text(
            stringResource(R.string.voice_input_settings_pause_length_desc),
            style = Typography.SmallMl,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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

@Composable
fun BoyboardCleanupSection() {
    if (!BoyboardSpeech.isInitialized()) return
    val configState by BoyboardSpeech.textProcSettings.config.collectAsState(initial = null)
    val config = configState ?: return
    val scope = rememberCoroutineScope()
    val settings = BoyboardSpeech.textProcSettings
    val english = config.isEnglish

    Column {
        // Section header: FUTO's in-page header pattern (Heading.Medium inset
        // 16dp), then the switches as native SettingToggleRaw rows.
        Text(
            stringResource(R.string.voice_input_settings_cleanup_title),
            style = Typography.Heading.Medium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
        )
        Text(
            stringResource(R.string.voice_input_settings_cleanup_desc),
            style = Typography.SmallMl,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
        )

        BoyboardSwitchRow(
            title = stringResource(R.string.voice_input_settings_cleanup_fillers),
            supporting = englishNote(english, R.string.voice_input_settings_cleanup_fillers_desc),
            checked = config.removeFillers,
            enabled = english,
        ) { on -> scope.launch { settings.setRemoveFillers(on) } }

        BoyboardSwitchRow(
            title = stringResource(R.string.voice_input_settings_cleanup_commands),
            supporting = englishNote(english, R.string.voice_input_settings_cleanup_commands_desc),
            checked = config.spokenCommands,
            enabled = english,
        ) { on -> scope.launch { settings.setSpokenCommands(on) } }

        // Punctuation words belong to Voice commands: greyed out while it is
        // off (the store reads them as commands && stored).
        BoyboardSwitchRow(
            title = stringResource(R.string.voice_input_settings_cleanup_punctuation),
            supporting = englishNote(english, R.string.voice_input_settings_cleanup_punctuation_desc),
            checked = config.spokenPunctuation,
            enabled = english && config.spokenCommands,
        ) { on -> scope.launch { settings.setSpokenPunctuation(on) } }

        BoyboardSwitchRow(
            title = stringResource(R.string.voice_input_settings_cleanup_itn),
            supporting = englishNote(english, R.string.voice_input_settings_cleanup_itn_desc),
            checked = config.numbersAsDigits,
            enabled = english,
        ) { on -> scope.launch { settings.setNumbersAsDigits(on) } }

        BoyboardSwitchRow(
            title = stringResource(R.string.voice_input_settings_cleanup_capitalize),
            supporting = stringResource(R.string.voice_input_settings_cleanup_capitalize_desc),
            checked = config.capitalizeSentences,
            enabled = true,
        ) { on -> scope.launch { settings.setCapitalizeSentences(on) } }
    }
}

/** The rule's description, or "English only" when the cleanup language is not English. */
@Composable
private fun englishNote(english: Boolean, @StringRes desc: Int): String =
    if (english) stringResource(desc) else stringResource(R.string.voice_input_settings_cleanup_english_only)

/** A cleanup switch as FUTO's native toggle row (greyed out while disabled). */
@Composable
private fun BoyboardSwitchRow(
    title: String,
    supporting: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    SettingToggleRaw(
        title = title,
        enabled = checked,
        subtitle = supporting,
        disabled = !enabled,
        setValue = onChange,
    )
}

// ---------------------------------------------------------------- Shared bits

/** A settings row: title over a supporting line, whole row clickable. */
@Composable
private fun BoyboardSettingRow(label: String, supporting: String, onClick: () -> Unit) {
    SettingItem(
        title = label,
        subtitle = supporting,
        onClick = onClick,
    ) {
        // No trailing control; the current value is the supporting line.
    }
}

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