package org.futo.inputmethod.latin.uix.actions

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.marmalade.stt.speech.EngineHold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.futo.inputmethod.latin.ATLCompat
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.RECOGNITION_LANGUAGE_KEYBOARD
import org.futo.inputmethod.latin.uix.ANIMATE_BUBBLE
import org.futo.inputmethod.latin.uix.AUDIO_FOCUS
import org.futo.inputmethod.latin.uix.Action
import org.futo.inputmethod.latin.uix.ActionWindow
import org.futo.inputmethod.latin.uix.CAN_EXPAND_SPACE
import org.futo.inputmethod.latin.uix.CloseResult
import org.futo.inputmethod.latin.uix.DISALLOW_SYMBOLS
import org.futo.inputmethod.latin.uix.ENABLE_SOUND
import org.futo.inputmethod.latin.uix.KeyboardManagerForAction
import org.futo.inputmethod.latin.uix.PREFER_BLUETOOTH
import org.futo.inputmethod.latin.uix.PersistentActionState
import org.futo.inputmethod.latin.uix.ResourceHelper
import org.futo.inputmethod.latin.uix.USE_PERSONAL_DICT
import org.futo.inputmethod.latin.uix.USE_VAD_AUTOSTOP
import org.futo.inputmethod.latin.uix.VERBOSE_PROGRESS
import org.futo.inputmethod.latin.RichInputMethodManager
import org.futo.inputmethod.latin.uix.getSetting
import org.futo.inputmethod.latin.uix.getSettingBlocking
import org.futo.inputmethod.latin.uix.setSetting
import org.futo.inputmethod.latin.uix.settings.SettingsActivity
import org.futo.inputmethod.latin.uix.utils.ModelOutputSanitizer
import org.futo.inputmethod.latin.xlm.UserDictionaryObserver
import org.futo.inputmethod.updates.openURI
import org.futo.voiceinput.shared.BUILTIN_ENGLISH_MODEL
import org.futo.voiceinput.shared.BoyboardSpeech
import org.futo.inputmethod.latin.uix.settings.pages.boyboard.BiasListStore
import org.futo.voiceinput.shared.ModelDoesNotExistException
import org.futo.voiceinput.shared.RecognizerView
import org.futo.voiceinput.shared.RecognizerViewListener
import org.futo.voiceinput.shared.RecognizerViewSettings
import org.futo.voiceinput.shared.RecordingSettings
import org.futo.voiceinput.shared.SoundPlayer
import org.futo.voiceinput.shared.types.Language
import org.futo.voiceinput.shared.types.ModelLoader
import org.futo.voiceinput.shared.types.getLanguageFromWhisperString
import org.futo.voiceinput.shared.ui.MicrophoneDeviceState
import org.futo.voiceinput.shared.whisper.DecodingConfiguration
import org.futo.voiceinput.shared.whisper.ModelManager
import org.futo.voiceinput.shared.whisper.MultiModelRunConfiguration
import java.util.Locale

val SystemVoiceInputAction = Action(
    icon = R.drawable.mic_fill,
    name = R.string.action_system_voice_input_title,
    simplePressImpl = { it, _ ->
        it.triggerSystemVoiceInput()
    },
    persistentState = null,
    windowImpl = null,
    shownInEditor = false
)


@Composable
fun NoModelInstalled(locale: Locale) {
    val context = LocalContext.current
    Box(modifier = Modifier
        .fillMaxSize()
        .clickable(
            enabled = true,
            onClickLabel = null,
            onClick = {
                context.openURI("https://keyboard.futo.tech/voice-input-models", true)
            },
            role = null,
            indication = null,
            interactionSource = remember { MutableInteractionSource() })) {
        Text(
            stringResource(
                R.string.action_voice_input_no_model_for_language_x_installed,
                locale.getDisplayName(locale)
            ), modifier = Modifier
                .align(Alignment.Center)
                .padding(8.dp), textAlign = TextAlign.Center)
    }
}

class VoiceInputPersistentState(val manager: KeyboardManagerForAction) : PersistentActionState {
    val modelManager = ModelManager(manager.getContext())
    val soundPlayer: SoundPlayer? = if(ATLCompat.IsATL) null else SoundPlayer(manager.getContext())
    val userDictionaryObserver = UserDictionaryObserver(manager.getContext())

    override suspend fun cleanUp() {
        modelManager.cleanUp()
    }

    override fun close() {
        runBlocking { modelManager.cleanUp() }
        userDictionaryObserver.unregister()
    }
}

private class VoiceInputActionWindow(
    val manager: KeyboardManagerForAction, val state: VoiceInputPersistentState,
    val model: ModelLoader, val locales: List<Locale>
) : ActionWindow(), RecognizerViewListener {
    val context = manager.getContext()

    // Boyboard: the voice-input surface holds the engine's model while this
    // window is on screen — the same claim Marmalade's VoiceInputService
    // takes from onStartInputView to onFinishInputView. It keeps repeated
    // dictations within one open window from reloading the model, and
    // closing the window hands the model back to SpeechEngineManager's
    // warm-hold (linger) / onTrimMemory policy instead of freeing it the
    // moment the session ends. preload = false: the session that starts
    // right away loads the model itself (upstream's IME surface does the
    // same); the hold is a claim, not a load.
    private val engineHold = BoyboardSpeech.manager().hold(preload = false)

    private var shouldPlaySounds: Boolean = false
    private fun loadSettings(): RecognizerViewSettings {
        val enableSound = context.getSetting(ENABLE_SOUND)
        val verboseFeedback = false//context.getSetting(VERBOSE_PROGRESS)
        val disallowSymbols = context.getSetting(DISALLOW_SYMBOLS)
        val useBluetoothAudio = context.getSetting(PREFER_BLUETOOTH)
        val requestAudioFocus = context.getSetting(AUDIO_FOCUS)
        val canExpandSpace = context.getSetting(CAN_EXPAND_SPACE)
        val useVAD = context.getSetting(USE_VAD_AUTOSTOP)
        val usePersonalDict = context.getSetting(USE_PERSONAL_DICT)
        val animateBubble = context.getSetting(ANIMATE_BUBBLE)

        val primaryModel = model
        val languageSpecificModels = mutableMapOf<Language, ModelLoader>()
        val allowedLanguages = locales.mapNotNull { getLanguageFromWhisperString(it.language) }.toSet()
        val glossary = if(usePersonalDict) {
            state.userDictionaryObserver.getWords(locales).filter { it.shortcut.isNullOrEmpty() }.map { it.word }
        } else {
            emptyList()
        }

        shouldPlaySounds = enableSound

        // Recognition-language mode (Boyboard): "Keyboard language" hands the
        // recognizer a provider for the IME's current subtype locale; the other
        // modes pass null so the Marmalade store decides (pin or auto-detect).
        // getSettingBlocking: the provider is called at session start, off the
        // Compose snapshot machinery, in the IME process where DataStore lives.
        val keyboardLocaleProvider: (() -> java.util.Locale?)? =
            if (context.getSettingBlocking(RECOGNITION_LANGUAGE_KEYBOARD)) {
                // Read live: a subtype switch while the window is open must be
                // honored at the next session start.
                { RichInputMethodManager.getInstance().currentSubtypeLocales.firstOrNull() }
            } else {
                null
            }

        // Personal-word bias (Boyboard): the active engine's sticky BiasList
        // selected by recency within the user's cap, encoded for sherpa —
        // only when the feature is on (opt-in, off by default). Read live at
        // each session start: a toggle or a grown list applies next dictation.
        // Blocking DataStore reads are fine here (session start, IME process,
        // same pattern as getSettingBlocking for keyboardLocale).
        val personalWordsProvider: (() -> String?)? = {
            // The active engine decides which sticky list applies. Blocking
            // DataStore read: session start, background thread — the recognizer
            // resolves this off Main (same pattern as the manager's own reads).
            BiasListStore.sessionHotwords(context, BoyboardSpeech.activeEngineIdBlocking())
        }

        return RecognizerViewSettings(
            shouldShowInlinePartialResult = false,
            shouldShowVerboseFeedback = verboseFeedback,
            shouldAnimateBubble = animateBubble,
            modelRunConfiguration = MultiModelRunConfiguration(
                primaryModel = primaryModel,
                languageSpecificModels = languageSpecificModels
            ),
            decodingConfiguration = DecodingConfiguration(
                glossary = glossary,
                languages = allowedLanguages,
                suppressSymbols = disallowSymbols
            ),
            recordingConfiguration = RecordingSettings(
                preferBluetoothMic = useBluetoothAudio,
                requestAudioFocus = requestAudioFocus,
                canExpandSpace = canExpandSpace,
                useVADAutoStop = useVAD
            ),
            keyboardLocale = keyboardLocaleProvider,
            personalWords = personalWordsProvider,
        )
    }

    private var recognizerView: MutableState<RecognizerView?> = mutableStateOf(null)
    private var modelException: MutableState<ModelDoesNotExistException?> = mutableStateOf(null)

    private val initJob = manager.getLifecycleScope().launch(Dispatchers.Default) {
        yield()
        val settings = loadSettings()

        yield()
        val recognizerView = try {
            RecognizerView(
                context = manager.getContext(),
                listener = this@VoiceInputActionWindow,
                settings = settings,
                lifecycleScope = manager.getLifecycleScope(),
                modelManager = state.modelManager
            )
        } catch(e: ModelDoesNotExistException) {
            modelException.value = e
            return@launch
        }

        this@VoiceInputActionWindow.recognizerView.value = recognizerView

        //yield()
        recognizerView.reset()

        //yield()
        recognizerView.start()
    }

    private var inputTransaction = manager.createInputTransaction()

    @Composable
    private fun ModelDownloader(modelException: ModelDoesNotExistException) {
        NoModelInstalled(locales.firstOrNull() ?: Locale.ROOT)
    }

    @Composable
    override fun windowName(): String {
        return stringResource(R.string.action_voice_input_title)
    }

    @Composable
    override fun WindowContents(keyboardShown: Boolean) {
        Box(modifier = Modifier
            .fillMaxSize()
            .clickable(
                enabled = true,
                onClickLabel = null,
                onClick = { recognizerView.value?.finish() },
                role = null,
                indication = null,
                interactionSource = remember { MutableInteractionSource() })
            .semantics(mergeDescendants = true) {
                traversalIndex = -1.0f
            }) {
            Box(modifier = Modifier.align(Alignment.Center)) {
                when {
                    modelException.value != null -> ModelDownloader(modelException.value!!)
                    recognizerView.value != null -> recognizerView.value!!.Content()
                }
            }
        }
    }

    override fun close(): CloseResult {
        if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
            android.util.Log.w("VoiceInputTxn", "close(): cancelling txn (wasFinished=$wasFinished)")
        }
        inputTransaction.cancel()
        runBlocking { initJob.cancelAndJoin() }
        recognizerView.value?.cancel()
        state.modelManager.cancelAll()
        // After the session is torn down, like upstream's onFinishInputView
        // (abort() then closeEngineHold()).
        engineHold.close()
        return CloseResult.Default
    }

    private var wasFinished = false
    private var cancelPlayed = false
    override fun cancelled() {
        if (!wasFinished) {
            if (shouldPlaySounds && !cancelPlayed) {
                state.soundPlayer?.playCancelSound()
                cancelPlayed = true
            }
            inputTransaction.cancel()
        }
    }

    override fun recordingStarted(device: MicrophoneDeviceState) {
        if (shouldPlaySounds) {
            state.soundPlayer?.playStartSound()
        }

        // Only set the setting if bluetooth is available, else it would reset the setting
        // every time it's used without a bluetooth device connected.
        if(device.bluetoothAvailable) {
            manager.getLifecycleScope().launch {
                context.setSetting(PREFER_BLUETOOTH, device.bluetoothActive)
            }
        }
    }

    override fun finished(result: String) {
        wasFinished = true

        manager.getLifecycleScope().launch(Dispatchers.Main) {
            val sanitized = ModelOutputSanitizer.sanitize(result, inputTransaction.textContext)
            // Boyboard: never erase shown text. A blank result means the engine delivered
            // no usable Final (NoSpeech, an empty stop-time decode, or a silence-judged
            // one); commit("") would clear the composing preview and insert nothing — the
            // "text completely removed" bug. Cancel instead: ActionInputTransactionIME's
            // cancel() commits the last partial shown (or "" when no partial ever was,
            // which is then a no-op).
            if (sanitized.isBlank()) {
                inputTransaction.cancel()
            } else {
                inputTransaction.commit(sanitized)
            }
            if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                android.util.Log.w("VoiceInputTxn", "finished(): sanitized=[${sanitized.take(200)}] blank=${sanitized.isBlank()} raw=[${result.take(250)}]")
                android.util.Log.w("VoiceInputTxn", "finished(): beforeCursor=[${inputTransaction.textContext?.beforeCursor}] afterCursor=[${inputTransaction.textContext?.afterCursor}]")
            }
            manager.announce(result)
            manager.closeActionWindow()
        }
    }

    override fun partialResult(result: String) {
        manager.getLifecycleScope().launch(Dispatchers.Main) {
            val sanitized = ModelOutputSanitizer.sanitize(result, inputTransaction.textContext)
            if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                android.util.Log.d("VoiceInputTxn", "partialResult(): len=${sanitized.length} [${sanitized.take(200)}]")
            }
            inputTransaction.updatePartial(sanitized)
        }
    }

    override fun requestPermission(onGranted: () -> Unit, onRejected: () -> Unit): Boolean {
        return false
    }

    override fun openSettings() {
        // Boyboard: a model error now means the Marmalade engine's files are
        // missing/unusable, so open the Voice Input settings (Speech engine
        // section) instead of the whisper-era Languages & Models page.
        SettingsActivity.openToNavDest(context, "voiceInput")
    }
}

// Boyboard: repurposed from the whisper-era "no model for this language"
// window — with no Marmalade engine installed, tapping the mic lands here
// instead of a dead recognizer; tapping the message opens the Speech engine
// section of the settings (the engine picker).
private class VoiceInputNoModelWindow : ActionWindow() {
    @Composable
    override fun windowName(): String {
        return stringResource(R.string.action_voice_input_title)
    }

    @Composable
    override fun WindowContents(keyboardShown: Boolean) {
        val context = LocalContext.current
        Box(modifier = Modifier
            .fillMaxSize()
            .clickable(
                enabled = true,
                onClickLabel = null,
                onClick = {
                    SettingsActivity.openToNavDest(context, "voiceInput")
                },
                role = null,
                indication = null,
                interactionSource = remember { MutableInteractionSource() })) {
            Text(
                stringResource(R.string.action_voice_input_no_engine_installed),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(8.dp), textAlign = TextAlign.Center)
        }
    }
}

val VoiceInputAction = Action(icon = R.drawable.mic_fill,
    name = R.string.action_voice_input_title,
    simplePressImpl = null,
    keepScreenAwake = true,
    persistentState = { VoiceInputPersistentState(it) },
    windowImpl = { manager, persistentState ->
        val locales = manager.getActiveLocales()

        // Boyboard: with no engine installed there is nothing to dictate
        // with — open the no-engine window, a guide to the engine picker,
        // instead of a recognizer that can only fail. NOT-initialized counts
        // the same way: on a direct-boot-locked device init is deferred
        // (BoyboardSpeech.init), manager() would throw, and the no-engine
        // window is the honest answer until the graph exists.
        if (!BoyboardSpeech.isInitialized() || !BoyboardSpeech.hasInstalledEngine()) {
            VoiceInputNoModelWindow()
        } else {
            // Boyboard: dictation runs on the embedded Marmalade STT engine
            // (SttRecognizer), which ignores the whisper model entirely — so don't gate
            // on a whisper model. When none matches the locale, the built-in English
            // model serves only as an inert placeholder for the window's now-unused
            // ModelLoader parameter; it is never loaded for inference.
            val model = ResourceHelper.tryFindingVoiceInputModelForLocale(manager.getContext(), locales.firstOrNull() ?: Locale.ROOT)
                ?: BUILTIN_ENGLISH_MODEL

            VoiceInputActionWindow(
                manager = manager, state = persistentState as VoiceInputPersistentState,
                locales = locales, model = model
            )
        }
    }
)