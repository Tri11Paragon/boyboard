package org.futo.inputmethod.latin.uix.settings.pages

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import app.marmalade.stt.install.EngineRecommender
import app.marmalade.stt.install.InstallState
import app.marmalade.stt.install.SttEngineCatalog
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.setSetting
import org.futo.inputmethod.latin.uix.settings.BottomSpacer
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.voiceinput.shared.BoyboardSpeech

/**
 * Boyboard — the first-run welcome: the engine pick with a recommendation.
 *
 * A fresh install has no speech engine, and the mic key has nothing to
 * dictate with; this screen is the answer to "they shouldn't have to
 * remember to go into the voice settings". It replaces the settings home
 * (via [BoyboardWelcomeGate], hooked into SettingsActivity) exactly while
 * no engine is installed and the welcome has not been skipped, and it takes
 * itself out of the way once an engine finishes installing.
 *
 * The recommendation is Marmalade's engine recommender ([EngineRecommender],
 * reached through [BoyboardSpeech.calibrator]'s `recommend()`: the phone's
 * language, RAM and measured speed pick the engine, and a one-line why
 * shows under it). The two Parakeet engines — Boyboard's stance on what
 * most people want — are always listed; the recommended one is listed
 * first, badged. Download/progress/Use/In-use/Delete are the very rows of
 * the Speech engine section ([BoyboardSttEngineRow]), so both places behave
 * identically.
 *
 * Like Marmalade's onboarding guide: an engine that finishes installing
 * while the welcome is open gets selected (dictation works right after),
 * while an engine already installed on arrival is not auto-selected — the
 * user may have picked another since.
 */

val BoyboardWelcomeDismissed = SettingsKey(
    booleanPreferencesKey("boyboard_welcome_dismissed"),
    false
)

/**
 * Shows [main] (the settings home) unless this is a first run with no
 * speech engine installed; shows the welcome instead. Skipping is permanent
 * — the mic-key guide (VoiceInputAction's no-engine window) still leads to
 * the engine picker afterwards.
 */
@Composable
fun BoyboardWelcomeGate(main: @Composable () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val showWelcome = BoyboardSpeech.isInitialized()
            && !BoyboardSpeech.hasInstalledEngine()
            && !useDataStoreValue(BoyboardWelcomeDismissed)
    if (!showWelcome) {
        main()
        return
    }
    BoyboardWelcomeScreen(onFinished = {
        // Not runBlocking: this fires on the UI thread and setSetting hits
        // DataStore — blocking here is an ANR stake. Launch instead; the gate
        // recomposes off the DataStore flow once the write lands.
        scope.launch { context.setSetting(BoyboardWelcomeDismissed, true) }
    })
}

@Composable
private fun BoyboardWelcomeScreen(onFinished: () -> Unit) {
    var recommendation by remember { mutableStateOf<EngineRecommender.Recommendation?>(null) }
    var checked by remember { mutableStateOf(false) }
    var finishedEngine by remember { mutableStateOf<String?>(null) }

    // The recommendation for this phone. recommend() measures the phone's
    // speed once (about a second, the first time) and stores the choice; a
    // failure leaves the recommendation null and the engines stand alone.
    LaunchedEffect(Unit) {
        recommendation = runCatching { BoyboardSpeech.calibrator.recommend() }.getOrNull()
        checked = true
    }

    // Engines on screen: the recommendation first, then the two Parakeet
    // engines, deduplicated (when the recommendation is one of those two it
    // is shown once, badged).
    val engineIds = remember(recommendation) {
        listOfNotNull(recommendation?.engine?.id, PARAKEET_ULTRA_ID, PARAKEET_110M_ID).distinct()
    }

    // An engine that finishes installing while the welcome is open gets
    // selected, so dictation works right after; one already installed on
    // arrival is left alone — only transitions count, as in Marmalade's
    // onboarding guide.
    LaunchedEffect(engineIds) {
        engineIds.forEach { id ->
            launch {
                BoyboardSpeech.installer.state(id)
                    .map { it is InstallState.Installed }
                    .distinctUntilChanged()
                    .drop(1)
                    .filter { it }
                    .collect {
                        finishedEngine = id
                        BoyboardSpeech.settings.setSelectedEngine(id)
                    }
            }
        }
    }

    ScrollableList {
        ScreenTitle(stringResource(R.string.boyboard_welcome_title))

        Text(
            stringResource(R.string.boyboard_welcome_body),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp, 8.dp),
            style = MaterialTheme.typography.bodyMedium,
        )

        recommendation?.let { rec ->
            Column(modifier = Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp)) {
                Text(
                    stringResource(R.string.boyboard_welcome_recommended),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    recommendationReason(rec),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } ?: run {
            if (!checked) {
                Text(
                    stringResource(R.string.boyboard_welcome_checking),
                    modifier = Modifier.padding(16.dp, 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        engineIds.forEach { id ->
            BoyboardWelcomeEngineRow(engineId = id)
        }

        Button(
            onClick = onFinished,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                stringResource(
                    if (finishedEngine != null) R.string.boyboard_welcome_done
                    else R.string.boyboard_welcome_skip
                )
            )
        }

        BottomSpacer()
    }
}

/**
 * The engine row, with the catalog's name/size/languages for engines beyond
 * the two Parakeets (whose rows keep the section's hand-written strings).
 */
@Composable
private fun BoyboardWelcomeEngineRow(engineId: String) {
    val (name, detail) = when (engineId) {
        PARAKEET_ULTRA_ID ->
            stringResource(R.string.voice_input_settings_engine_ultra_name) to
                    stringResource(R.string.voice_input_settings_engine_ultra_detail)

        PARAKEET_110M_ID ->
            stringResource(R.string.voice_input_settings_engine_small_name) to
                    stringResource(R.string.voice_input_settings_engine_small_detail)

        else -> {
            val descriptor = SttEngineCatalog.byId(engineId)
            (descriptor?.displayName ?: engineId) to stringResource(
                R.string.boyboard_welcome_engine_detail,
                (descriptor?.sizeBytes ?: 0L) / 1_000_000,
                descriptor?.languages?.distinct()?.size ?: 0,
            )
        }
    }
    BoyboardSttEngineRow(engineId = engineId, displayName = name, detail = detail)
}

/** The recommendation's one line of why, per Marmalade's recommender reason. */
@Composable
private fun recommendationReason(rec: EngineRecommender.Recommendation): String {
    if (!rec.languageCovered) {
        return stringResource(R.string.boyboard_welcome_reason_uncovered)
    }
    return stringResource(
        when (rec.reason) {
            EngineRecommender.Reason.BEST_FIT -> R.string.boyboard_welcome_reason_best_fit
            EngineRecommender.Reason.LIGHTER_FOR_PHONE -> R.string.boyboard_welcome_reason_lighter
            EngineRecommender.Reason.MAY_BE_SLOW -> R.string.boyboard_welcome_reason_slow
            EngineRecommender.Reason.LOW_MEMORY -> R.string.boyboard_welcome_reason_low_memory
        }
    )
}