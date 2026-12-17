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
import app.marmalade.stt.install.InstallState
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.settings.SettingItem
import org.futo.inputmethod.latin.uix.settings.SettingToggleRaw
import org.futo.inputmethod.latin.uix.theme.Typography
import org.futo.voiceinput.shared.BoyboardSpeech

/**
 * Boyboard — the Marmalade STT engine management section of FUTO's Voice Input
 * settings (Phase 2d, extended with engine deletion and Keep-engine-ready).
 *
 * FUTO's built-in voice input runs on the embedded Marmalade engine (see
 * SttRecognizer / BoyboardSpeech), but an engine's model files are not in the
 * APK — they download at runtime. This section lets the user pull the two
 * Parakeet engines without leaving the keyboard settings: name + size + a
 * Download button with live progress, which engine dictation actually uses
 * ("In use"), a Use button to switch between installed engines, and Delete
 * (with confirmation) to free a model's files. "Keep engine ready" is the
 * engine's keepModelLoaded setting: hold the model in memory between
 * dictations for faster starts, at the cost of memory.
 *
 * The rows are FUTO's own settings components (SettingItem / SettingToggleRaw)
 * so the section reads like the rest of the settings — same 20sp row titles,
 * same row height and icon gutter — and picks up the framework's future
 * styling changes for free instead of drifting as a hand-rolled Material3
 * block. Bindings are unchanged: BoyboardSpeech.installer (InstallState
 * StateFlow, uninstall), BoyboardSpeech.downloads (start), BoyboardSpeech.settings
 * (prefs Flow + setters), and BoyboardSpeech.manager().activeEngine — the same
 * StateFlow SpeechEngineManager resolves its engine choice from, so it updates
 * live when another engine is picked. Engine ids match stt-core's
 * SttEngineCatalog; sizes are the catalog's file totals.
 */

// SttEngineCatalog ids. Kept as literals so this file does not depend on
// catalog internals; they are stable for these two engines.
// internal: the first-run welcome (BoyboardWelcome.kt) shows the same rows.
internal const val PARAKEET_ULTRA_ID = "parakeet-ultra"
internal const val PARAKEET_110M_ID = "parakeet-tdt-110m-en"

private const val TAG = "BoyboardSttEngines"

@Composable
fun BoyboardSttEngineSection() {
    // init() runs from the Application class, so this is only false in edge
    // cases (e.g. a provider crash); render nothing rather than touch the
    // lateinit graph.
    if (!BoyboardSpeech.isInitialized()) return
    val prefsState by BoyboardSpeech.settings.prefs.collectAsState(initial = null)

    Column {
        // Section header: FUTO's in-page header pattern — a Heading.Medium text
        // inset 16dp (the same style as Home.kt/Typing.kt) — followed by the
        // rows as native SettingItems, full-width like every other row on the
        // page.
        Text(
            stringResource(R.string.voice_input_settings_engine_title),
            style = Typography.Heading.Medium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
        )
        Text(
            stringResource(R.string.voice_input_settings_engine_desc),
            style = Typography.SmallMl,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
        )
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
        prefsState?.let { prefs ->
            BoyboardKeepReadyRow(checked = prefs.keepModelLoaded)
        }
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
    // Compute the download progress body up front and hand SettingItem a plain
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
    SettingItem(
        title = displayName,
        // While downloading, the row body shows live progress in place of the
        // size/language detail (SettingItem shows subtitle or subcontent, not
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
private fun BoyboardKeepReadyRow(checked: Boolean) {
    val scope = rememberCoroutineScope()
    SettingToggleRaw(
        title = stringResource(R.string.voice_input_settings_keep_ready),
        enabled = checked,
        subtitle = stringResource(R.string.voice_input_settings_keep_ready_desc),
        setValue = { on ->
            scope.launch {
                runCatching { BoyboardSpeech.settings.setKeepModelLoaded(on) }
                    .onFailure { Log.w(TAG, "Keep-engine-ready setting failed", it) }
            }
        },
    )
}