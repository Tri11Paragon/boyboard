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
import androidx.compose.material3.Switch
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
 * Backed by BoyboardSpeech.installer (InstallState StateFlow, uninstall),
 * BoyboardSpeech.downloads (start), BoyboardSpeech.settings (prefs Flow +
 * setters), and BoyboardSpeech.manager().activeEngine — the same StateFlow
 * SpeechEngineManager resolves its engine choice from, so it updates live
 * when another engine is picked. Engine ids match stt-core's SttEngineCatalog;
 * sizes are the catalog's file totals.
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

    Column(modifier = Modifier.padding(16.dp)) {
        // Section headers use FUTO's Heading.Medium (20sp, the same style as
        // the in-page headers in Home.kt/Typing.kt) so they read as separators;
        // option rows below keep the smaller Material3 body sizes.
        Text(
            stringResource(R.string.voice_input_settings_engine_title),
            style = Typography.Heading.Medium,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            stringResource(R.string.voice_input_settings_engine_desc),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        BoyboardSttEngineRow(
            engineId = PARAKEET_ULTRA_ID,
            displayName = stringResource(R.string.voice_input_settings_engine_ultra_name),
            detail = stringResource(R.string.voice_input_settings_engine_ultra_detail),
        )
        Spacer(Modifier.height(10.dp))
        BoyboardSttEngineRow(
            engineId = PARAKEET_110M_ID,
            displayName = stringResource(R.string.voice_input_settings_engine_small_name),
            detail = stringResource(R.string.voice_input_settings_engine_small_detail),
        )
        prefsState?.let { prefs ->
            Spacer(Modifier.height(8.dp))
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

    Row(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(displayName, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        val s = state
        when {
            // The engine dictation is actually using. Only marked when its files
            // are present — with nothing installed the active choice is just the
            // catalog default, which would be a lie to mark "In use".
            s is InstallState.Installed && activeEngine.id == engineId -> Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.voice_input_settings_engine_in_use),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                BoyboardDeleteTextButton { confirmingDelete = true }
            }

            // Files on disk but not the active engine: offer the switch.
            s is InstallState.Installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.voice_input_settings_engine_installed),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    scope.launch { BoyboardSpeech.settings.setSelectedEngine(engineId) }
                }) {
                    Text(stringResource(R.string.voice_input_settings_engine_use))
                }
                BoyboardDeleteTextButton { confirmingDelete = true }
            }

            s is InstallState.Downloading -> {
                val fraction =
                    if (s.totalBytes > 0) s.bytesDone.toFloat() / s.totalBytes else 0f
                Column(modifier = Modifier.weight(1f)) {
                    LinearProgressIndicator(
                        progress = fraction,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(
                            R.string.voice_input_settings_engine_progress,
                            s.bytesDone / 1_000_000,
                            s.totalBytes / 1_000_000,
                            s.currentFile,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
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
                            style = MaterialTheme.typography.bodySmall,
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.voice_input_settings_keep_ready),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                stringResource(R.string.voice_input_settings_keep_ready_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = { on ->
                scope.launch {
                    runCatching { BoyboardSpeech.settings.setKeepModelLoaded(on) }
                        .onFailure { Log.w(TAG, "Keep-engine-ready setting failed", it) }
                }
            },
        )
    }
}