package org.futo.inputmethod.latin.uix.settings.pages

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.marmalade.stt.install.InstallState
import kotlinx.coroutines.launch
import org.futo.voiceinput.shared.BoyboardSpeech

/**
 * Boyboard Phase 2d — the minimal Marmalade STT engine download entry.
 *
 * FUTO's built-in voice input is now backed by the embedded Marmalade engine
 * (see SttRecognizer / BoyboardSpeech), but an engine's model files are not in
 * the APK — they download at runtime. This section lets the user pull the two
 * Parakeet engines without leaving the keyboard settings: name + size + a
 * Download button with live progress, plus which engine dictation actually
 * uses ("In use") and a Use button to switch between installed engines.
 * Marmalade's full engine-management UI (cards, license info, calibration,
 * delete) is Phase 4.
 *
 * Backed by BoyboardSpeech.installer (InstallState StateFlow),
 * BoyboardSpeech.downloads (start/cancel), and — for the "In use" mark —
 * BoyboardSpeech.manager().activeEngine, the same StateFlow SpeechEngineManager
 * resolves its engine choice from, so it updates live when another engine is
 * picked. Engine ids match stt-core's SttEngineCatalog (v1.2.3); sizes are the
 * catalog's file totals.
 */

// SttEngineCatalog ids (v1.2.3). Kept as literals so this file does not depend
// on catalog internals; they are stable for these two engines.
private const val PARAKEET_ULTRA_ID = "parakeet-ultra"
private const val PARAKEET_110M_ID = "parakeet-tdt-110m-en"

@Composable
fun BoyboardSttEngineSection() {
    Column(modifier = Modifier.padding(16.dp)) {
        Text(
            "Speech engine",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "Offline speech-to-text (Marmalade STT). Download an engine to enable dictation; tap Use to switch between installed engines.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        BoyboardSttEngineRow(
            engineId = PARAKEET_ULTRA_ID,
            displayName = "Parakeet Ultra",
            detail = "25 languages · ~670 MB · highest accuracy",
        )
        Spacer(Modifier.height(10.dp))
        BoyboardSttEngineRow(
            engineId = PARAKEET_110M_ID,
            displayName = "Parakeet 110M",
            detail = "English · ~137 MB · fast, small",
        )
    }
}

@Composable
private fun BoyboardSttEngineRow(
    engineId: String,
    displayName: String,
    detail: String,
) {
    // init() runs from the Application class, so this is only false in edge cases
    // (e.g. a provider crash); render nothing rather than touch the lateinit graph.
    if (!BoyboardSpeech.isInitialized()) return

    val state by BoyboardSpeech.installer.state(engineId).collectAsState()
    // The engine dictation actually uses right now; live-updates when another
    // engine is selected (SpeechEngineManager derives it from the same settings).
    val activeEngine by BoyboardSpeech.manager().activeEngine.collectAsState()
    val scope = rememberCoroutineScope()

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
            s is InstallState.Installed && activeEngine.id == engineId -> Text(
                "In use",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 6.dp),
            )

            // Files on disk but not the active engine: offer the switch.
            s is InstallState.Installed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Installed",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    scope.launch { BoyboardSpeech.settings.setSelectedEngine(engineId) }
                }) {
                    Text("Use")
                }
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
                        "${s.bytesDone / 1_000_000} / ${s.totalBytes / 1_000_000} MB · ${s.currentFile}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            s is InstallState.Paused -> Button(
                onClick = { BoyboardSpeech.downloads.start(engineId) },
            ) {
                Text("Resume")
            }

            else -> Button(
                onClick = { BoyboardSpeech.downloads.start(engineId) },
            ) {
                Text(
                    if (s is InstallState.Failed || s is InstallState.Corrupt) "Retry"
                    else "Download"
                )
            }
        }
    }
}