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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.marmalade.stt.install.InstallState
import org.futo.voiceinput.shared.BoyboardSpeech

/**
 * Boyboard Phase 2d — the minimal Marmalade STT engine download entry.
 *
 * FUTO's built-in voice input is now backed by the embedded Marmalade engine
 * (see SttRecognizer / BoyboardSpeech), but an engine's model files are not in
 * the APK — they download at runtime. This section lets the user pull the two
 * Parakeet engines without leaving the keyboard settings. It is deliberately
 * small: name + size + a Download button with live progress. Marmalade's full
 * engine-management UI (cards, license info, calibration, delete) is Phase 4.
 *
 * Backed by BoyboardSpeech.installer (InstallState StateFlow) and
 * BoyboardSpeech.downloads (start/cancel). Engine ids match stt-core's
 * SttEngineCatalog (v1.2.3); sizes are the catalog's file totals.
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
            "Offline speech-to-text (Marmalade STT). Download an engine to enable dictation.",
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

    Row(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.weight(1f)) {
            Text(displayName, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(8.dp))
        when (val s = state) {
            is InstallState.Installed -> Text(
                "Installed",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp),
            )

            is InstallState.Downloading -> {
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

            is InstallState.Paused -> Button(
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