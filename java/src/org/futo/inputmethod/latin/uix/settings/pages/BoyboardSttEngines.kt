package org.futo.inputmethod.latin.uix.settings.pages

import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import app.marmalade.stt.speech.OrtTuning
import app.marmalade.stt.install.SttEngineCatalog
import org.futo.inputmethod.latin.uix.settings.Tip
import app.marmalade.stt.data.SpeechPrefs
import app.marmalade.stt.install.InstallState
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.USE_SYSTEM_VOICE_INPUT
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardSliderRow
import org.futo.inputmethod.latin.uix.settings.boyboard.BoyboardToggleRow
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.theme.Typography
import org.futo.voiceinput.shared.BoyboardSpeech
import kotlin.math.roundToInt

/**
 * Boyboard — the Speech engine settings sub-page of FUTO's Voice input
 * settings (Phase 2d, extended with engine deletion and Keep-engine-ready,
 * then moved from an in-page section to its own FUTO-style sub-page).
 *
 * FUTO's built-in voice input runs on the embedded Marmalade engine (see
 * SttRecognizer / BoyboardSpeech), but an engine's model files are not in the
 * APK — they download at runtime. FUTO's pattern for a settings group that
 * needs its own space is a navigation row (icon + title + subtitle + arrow)
 * opening a dedicated UserSettingsMenu page — the shape the stock Voice input
 * page used for its whisper-era "Models" item, and Keyboard settings uses for
 * Size/More keys. The "Speech engine" row on the Voice input page opens this
 * page; the one-line description lives on that row (FUTO puts nav-item
 * descriptions there), not under an in-page header.
 *
 * The page lists the two Parakeet engines (name + size + languages) with a
 * Download button and live progress, which engine dictation actually uses
 * ("In use"), a Use button to switch between installed engines, and Delete
 * (with confirmation) to free a model's files. "Keep engine ready" is the
 * engine's keepModelLoaded setting: hold the model in memory between
 * dictations for faster starts, at the cost of memory. "Keep model after
 * dictation" slides the warm hold (#91): how long the model stays loaded
 * after the last dictation, from freeing it at once up to 15 minutes.
 *
 * The rows are Boyboard's own compact components (BoyboardRow /
 * BoyboardToggleRow / BoyboardSliderRow, uix/settings/boyboard) — FUTO's
 * SettingItem reserves an 80 dp icon gutter these pages don't need; see
 * docs/boyboard-settings-ui.md for the decision record. Bindings are
 * unchanged: BoyboardSpeech.installer
 * (InstallState StateFlow, uninstall), BoyboardSpeech.downloads (start),
 * BoyboardSpeech.settings (prefs Flow + setters), and BoyboardSpeech.manager()
 * .activeEngine — the same StateFlow SpeechEngineManager resolves its engine
 * choice from, so it updates live when another engine is picked. Engine ids
 * match stt-core's SttEngineCatalog; sizes are the catalog's file totals.
 *
 * Boyboard (#3/#4 of the approved work order): the page now lists the whole
 * SttEngineCatalog instead of only the two Parakeets, gated by the
 * developer-engines toggle (SpeechPrefs.developerEngines — the same store
 * flag upstream uses, off by default). BoyboardSttEngineRow stays the single
 * shared download/Use/In-use/Delete row (the welcome screen reuses it), so
 * both surfaces get the new engines and identical behavior. Descriptions
 * for engines beyond the two curated Parakeets come from the catalog's own
 * string resources (stt-core strings_engines.xml).
 */

// SttEngineCatalog ids. Kept as literals so this file does not depend on
// catalog internals; they are stable for these two engines.
// internal: the first-run welcome (BoyboardWelcome.kt) shows the same rows.
internal const val PARAKEET_ULTRA_ID = "parakeet-ultra"
internal const val PARAKEET_110M_ID = "parakeet-tdt-110m-en"

private const val TAG = "BoyboardSttEngines"

/**
 * Settings → Voice input → Speech engine. Registered in SettingsMenus, so it
 * gets its own nav route (title bar + back arrow) and its rows are searchable.
 *
 * The visibilityCheck mirrors the gate on the nav row (hidden while an
 * external voice engine is selected — the built-in engine's settings don't
 * apply then); it only affects the settings search, which skips menus whose
 * check fails. Inlined rather than shared with VoiceInput.kt's val: a
 * cross-file reference at construction time would create a top-level
 * class-initializer cycle (VoiceInputMenu needs this menu's navPath and vice
 * versa), which can NPE depending on which file initializes first.
 */
val BoyboardSpeechEngineMenu = UserSettingsMenu(
    title = R.string.voice_input_settings_engine_title,
    navPath = "boyboardSpeechEngine",
    registerNavPath = true,
    visibilityCheck = { useDataStoreValue(USE_SYSTEM_VOICE_INPUT) == false },
    settings = listOf(
        UserSetting(
            name = R.string.voice_input_settings_engine_title,
        ) {
            BoyboardCatalogEngines()
        },
        UserSetting(
            name = R.string.voice_input_settings_keep_ready,
        ) {
            BoyboardKeepReadyRow()
        },
        UserSetting(
            name = R.string.voice_input_settings_linger,
        ) {
            BoyboardLingerRow()
        },
    )
)

/**
 * The catalog's engines as rows, in catalog order: the two curated Parakeets
 * first (hand-written strings, as before), then every other user engine, then
 * the developer engines while the toggle is on. The toggle mirrors upstream's
 * SettingsScreen.developerEngines: off by default; while off, a developer
 * engine cannot run even as the stored choice (SttEngineCatalog.runnable).
 */
@Composable
private fun BoyboardCatalogEngines() {
    if (!BoyboardSpeech.isInitialized()) return
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val prefs = prefsState ?: return
    val scope = rememberCoroutineScope()

    BoyboardSttEngineRow(
        engineId = PARAKEET_ULTRA_ID,
        displayName = stringResource(R.string.voice_input_settings_engine_ultra_name),
        detail = stringResource(R.string.voice_input_settings_engine_ultra_detail),
    )
    BoyboardSttEngineRow(
        engineId = PARAKEET_110M_ID,
        displayName = stringResource(R.string.voice_input_settings_engine_small_name),
        detail = stringResource(R.string.voice_input_settings_engine_small_detail),
    )

    // Other user engines, catalog order; descriptions from stt-core's strings.
    for (engine in SttEngineCatalog.engines) {
        if (engine.id == PARAKEET_ULTRA_ID || engine.id == PARAKEET_110M_ID) continue
        if (engine.developer) continue
        BoyboardSttEngineRow(
            engineId = engine.id,
            displayName = engine.displayName,
            detail = stringResource(engine.description),
        )
    }

    if (prefs.developerEngines) {
        Tip(stringResource(R.string.voice_input_settings_engine_developer_banner))
        for (engine in SttEngineCatalog.engines) {
            if (!engine.developer) continue
            BoyboardSttEngineRow(
                engineId = engine.id,
                displayName = engine.displayName,
                detail = stringResource(engine.description),
            )
        }
    }

    BoyboardToggleRow(
        title = stringResource(R.string.voice_input_settings_engine_developer),
        subtitle = stringResource(R.string.voice_input_settings_engine_developer_desc),
        checked = prefs.developerEngines,
    ) { on -> scope.launch { BoyboardSpeech.settings.setDeveloperEngines(on) } }

    // ORT tuning (upstream's Settings → Developer → Runtime tuning, #31): the
    // preset id is stored via setOrtTuning; SpeechEngineManager.tuningFor
    // applies it at the next engine load. Same presets, labels and default
    // handling as upstream's dialog (DEFAULT clears the stored override).
    if (prefs.developerEngines) {
        BoyboardOrtTuningRow(prefs)
    }
}

/** Upstream's label for a tuning: "CPU", "CPU, no spinning", "CPU, no spinning, pinned to fast cores". */
@Composable
private fun ortTuningLabel(tuning: OrtTuning): String {
    val parts = buildList {
        add(stringResource(R.string.ort_tuning_cpu))
        if (!tuning.spinning) add(stringResource(R.string.ort_tuning_no_spinning))
        if (tuning.pin) add(stringResource(R.string.ort_tuning_pinned))
    }.joinToString(", ")
    return if (tuning == OrtTuning.DEFAULT) {
        stringResource(R.string.ort_tuning_default, parts)
    } else {
        parts
    }
}

@Composable
private fun BoyboardOrtTuningRow(prefs: SpeechPrefs) {
    val scope = rememberCoroutineScope()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val selected = (prefs.ortTuningId?.let { OrtTuning.parse(it) } ?: OrtTuning.DEFAULT).id

    BoyboardRow(
        title = stringResource(R.string.ort_tuning),
        subtitle = ortTuningLabel(OrtTuning.parse(selected) ?: OrtTuning.DEFAULT),
        onClick = { choosing = true },
    )
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.ort_tuning)) },
            text = {
                Column(
                    modifier = Modifier
                        .selectableGroup()
                        .verticalScroll(rememberScrollState()),
                ) {
                    for (preset in OrtTuning.PRESETS) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = preset.id == selected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        scope.launch {
                                            BoyboardSpeech.settings.setOrtTuning(
                                                preset.id.takeIf { it != OrtTuning.DEFAULT.id },
                                            )
                                        }
                                        choosing = false
                                    },
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = preset.id == selected, onClick = null)
                            Spacer(Modifier.width(16.dp))
                            Text(ortTuningLabel(preset), style = Typography.Body.Medium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosing = false }) {
                    Text(stringResource(R.string.voice_input_settings_cancel))
                }
            },
        )
    }
}

// internal: the first-run welcome (BoyboardWelcome.kt) reuses the row so
// download/Use/In-use/Delete behave identically in both places.
@Composable
internal fun BoyboardSttEngineRow(
    engineId: String,
    displayName: String,
    detail: String,
) {
    if (!BoyboardSpeech.isInitialized()) return

    val state by BoyboardSpeech.installer.state(engineId).collectAsState()
    // The engine dictation actually uses right now; live-updates when another
    // engine is selected (SpeechEngineManager derives it from the same settings).
    val activeEngine by BoyboardSpeech.manager().activeEngine.collectAsState()
    val scope = rememberCoroutineScope()
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }

    val s = state
    // Compute the download progress body up front and hand BoyboardRow a plain
    // reference. A lambda literal sitting as the last expression of the
    // subcontent argument — right after the stringResource(...) call — is
    // mis-parsed as that call's trailing lambda, so the lambda goes through a
    // typed local instead.
    val downloadSubcontent: (@Composable () -> Unit)? =
        if (s is InstallState.Downloading) {
            val fraction = if (s.totalBytes > 0) s.bytesDone.toFloat() / s.totalBytes else 0f
            val progress = stringResource(
                R.string.voice_input_settings_engine_progress,
                s.bytesDone / 1_000_000,
                s.totalBytes / 1_000_000,
                s.currentFile,
            )
            val content: @Composable () -> Unit = {
                Column {
                    LinearProgressIndicator(
                        progress = fraction,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        progress,
                        style = Typography.SmallMl,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            content
        } else null
    BoyboardRow(
        title = displayName,
        // While downloading, the row body shows live progress in place of the
        // size/language detail (BoyboardRow shows subtitle or subcontent, not
        // both).
        subtitle = if (s !is InstallState.Downloading) detail else null,
        subcontent = downloadSubcontent,
    ) {
        // Trailing control. The Downloading state draws its progress in the row
        // body, so it has no trailing control here.
        if (s !is InstallState.Downloading) {
            when {
                // The engine dictation is actually using. Only marked when its
                // files are present — with nothing installed the active choice
                // is just the catalog default, which would be a lie to mark
                // "In use".
                s is InstallState.Installed && activeEngine.id == engineId -> Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.voice_input_settings_engine_in_use),
                        style = Typography.SmallMl,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    BoyboardDeleteTextButton { confirmingDelete = true }
                }

                // Files on disk but not the active engine: offer the switch.
                s is InstallState.Installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        scope.launch { BoyboardSpeech.settings.setSelectedEngine(engineId) }
                    }) {
                        Text(stringResource(R.string.voice_input_settings_engine_use))
                    }
                    Spacer(Modifier.width(4.dp))
                    BoyboardDeleteTextButton { confirmingDelete = true }
                }

                s is InstallState.Paused -> Button(
                    onClick = { BoyboardSpeech.downloads.start(engineId) },
                ) {
                    Text(stringResource(R.string.voice_input_settings_engine_resume))
                }

                else -> Button(
                    onClick = { BoyboardSpeech.downloads.start(engineId) },
                ) {
                    Text(
                        stringResource(
                            if (s is InstallState.Failed || s is InstallState.Corrupt)
                                R.string.voice_input_settings_engine_retry
                            else
                                R.string.voice_input_settings_engine_download
                        )
                    )
                }
            }
        }
    }

    if (confirmingDelete) {
        val isActive = activeEngine.id == engineId
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = {
                Text(stringResource(R.string.voice_input_settings_delete_engine_title, displayName))
            },
            text = {
                Column {
                    Text(stringResource(R.string.voice_input_settings_delete_engine_desc))
                    if (isActive) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.voice_input_settings_delete_engine_in_use),
                            style = Typography.SmallMl,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmingDelete = false
                    scope.launch {
                        BoyboardSpeech.installer.uninstall(engineId).onFailure {
                            Log.w(TAG, "Engine delete failed", it)
                        }
                        // Deleting the selected engine would leave dictation
                        // without a model; hand over to another installed one
                        // (no-op when the active engine is still installed).
                        BoyboardSpeech.ensureUsableEngineSelected()
                    }
                }) {
                    Text(
                        stringResource(R.string.voice_input_settings_engine_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text(stringResource(R.string.voice_input_settings_cancel))
                }
            },
        )
    }
}

@Composable
private fun BoyboardDeleteTextButton(onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(
            stringResource(R.string.voice_input_settings_engine_delete),
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/** Settings → Keep engine ready: SpeechPrefs.keepModelLoaded. */
@Composable
private fun BoyboardKeepReadyRow() {
    if (!BoyboardSpeech.isInitialized()) return
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val checked = prefsState?.keepModelLoaded ?: return
    val scope = rememberCoroutineScope()
    BoyboardToggleRow(
        title = stringResource(R.string.voice_input_settings_keep_ready),
        checked = checked,
        subtitle = stringResource(R.string.voice_input_settings_keep_ready_desc),
    ) { on ->
        scope.launch {
            runCatching { BoyboardSpeech.settings.setKeepModelLoaded(on) }
                .onFailure { Log.w(TAG, "Keep-engine-ready setting failed", it) }
        }
    }
}

/**
 * Settings → Keep model after dictation: SpeechPrefs.lingerMinutes (the warm
 * hold, #91), in minutes. The drag-local value and save-on-release live in
 * [BoyboardSliderRow]. 0 frees the model at once; "Keep engine ready" keeps it
 * in memory indefinitely instead, which is why the slider stops at
 * [SpeechPrefs.MAX_LINGER_MINUTES].
 */
@Composable
private fun BoyboardLingerRow() {
    if (!BoyboardSpeech.isInitialized()) return
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)
    val prefs = prefsState ?: return
    val scope = rememberCoroutineScope()
    BoyboardSliderRow(
        title = stringResource(R.string.voice_input_settings_linger),
        description = stringResource(R.string.voice_input_settings_linger_desc),
        valueRange = SpeechPrefs.MIN_LINGER_MINUTES.toFloat()..SpeechPrefs.MAX_LINGER_MINUTES.toFloat(),
        // Whole-minute stops across 0…15.
        steps = SpeechPrefs.MAX_LINGER_MINUTES - SpeechPrefs.MIN_LINGER_MINUTES - 1,
        initialValue = prefs.lingerMinutes.toFloat(),
        valueText = { v ->
            val minutes = v.roundToInt()
            if (minutes == SpeechPrefs.MIN_LINGER_MINUTES) {
                stringResource(R.string.voice_input_settings_linger_now)
            } else {
                stringResource(R.string.voice_input_settings_linger_value, minutes)
            }
        },
        onFinished = { v ->
            val minutes = v.roundToInt()
            scope.launch { BoyboardSpeech.settings.setLingerMinutes(minutes) }
        },
    )
}