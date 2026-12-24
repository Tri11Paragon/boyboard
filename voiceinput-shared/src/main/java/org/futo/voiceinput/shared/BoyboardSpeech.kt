package org.futo.voiceinput.shared

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import app.marmalade.stt.cleanUpRemovedEngines
import app.marmalade.stt.data.DataStoreTextProcSettings
import app.marmalade.stt.data.SpeechSettings
import app.marmalade.stt.install.DownloadKeepAlive
import app.marmalade.stt.install.EngineRelease
import app.marmalade.stt.install.ModelDownloads
import app.marmalade.stt.install.ModelFilesDir
import app.marmalade.stt.install.ModelInstaller
import app.marmalade.stt.install.SttEngineCatalog
import app.marmalade.stt.install.UrlHttpFetcher
import app.marmalade.stt.speech.AndroidPhoneHardware
import app.marmalade.stt.speech.SmartTurnModel
import app.marmalade.stt.speech.SpeedCalibrator
import app.marmalade.stt.speech.SpeechEngineManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Boyboard: the process-wide singleton graph for the embedded Marmalade STT engine.
 *
 * Marmalade's app wired these with Hilt; :stt-core ships Hilt stripped (plain
 * constructors), so the app constructs and holds one set per process. Call [init]
 * once from the Application class (CrashLoggingApplication); it is idempotent, and
 * direct-boot aware: called before the user first unlocks, it defers to
 * ACTION_USER_UNLOCKED and builds nothing until then.
 *
 * The four app-provided interfaces are implemented inline here:
 *  - [ModelFilesDir]   -> Context.filesDir (the installer makes the models/ subdir)
 *  - [EngineRelease]   -> SpeechEngineManager.release(engineId), via a nullable ref
 *                         to break the installer <-> manager construction cycle
 *                         (upstream STT does the same with Hilt Lazy)
 *  - [UrlHttpFetcher]  -> stt-core's public no-arg constructor (no app impl needed)
 *  - [DownloadKeepAlive] -> no-op for now; downloads start while the keyboard UI is
 *                         front so the network is allowed. A foreground service is a
 *                         follow-up if background downloads matter (see contracts).
 */
object BoyboardSpeech {

    /**
     * One DataStore per process (DataStore throws if two instances open the same
     * file). Name/keys kept identical to upstream Marmalade so settings semantics —
     * and any future debug pull — match.
     */
    private val Context.sttDataStore: DataStore<Preferences> by
        preferencesDataStore(name = "marmalade_stt_settings")

    private const val TAG = "BoyboardSpeech"

    private var engineManager: SpeechEngineManager? = null

    @Volatile
    private var initialized = false

    /** True while init is deferred to unlock and the USER_UNLOCKED receiver is armed. */
    private var unlockReceiverArmed = false

    lateinit var settings: SpeechSettings
        private set
    lateinit var textProcSettings: DataStoreTextProcSettings
        private set
    lateinit var installer: ModelInstaller
        private set
    lateinit var downloads: ModelDownloads
        private set
    lateinit var calibrator: SpeedCalibrator
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The engine manager; throws if [init] has not run. */
    fun manager(): SpeechEngineManager =
        engineManager ?: error("BoyboardSpeech.init() must be called before manager()")

    /**
     * Boyboard: the active engine's id, read blocking (DataStore) — for
     * settings UIs and per-engine store keys at session start. Throws if
     * [init] has not run.
     */
    fun activeEngineIdBlocking(): String =
        kotlinx.coroutines.runBlocking { settings.current() }.activeEngine.id

    /** True once [init] has built the graph. */
    fun isInitialized(): Boolean = initialized

    /**
     * Boyboard: true when at least one non-developer engine's files are on
     * disk. The first-run welcome gate and the mic-key guard both ask this;
     * false before [init] (nothing can be checked yet).
     */
    fun hasInstalledEngine(): Boolean =
        initialized && SttEngineCatalog.engines.any { !it.developer && installer.installedModel(it.id) != null }

    @Synchronized
    fun init(context: Context) {
        val c = context.applicationContext
        // Direct boot: until the user first unlocks, credential-encrypted storage
        // (the settings DataStore, models under filesDir) is unavailable — touching
        // it here would throw. FUTO gates the same things on this check
        // (GeneralIME.onDeviceUnlocked et al.). Defer instead: arm a USER_UNLOCKED
        // receiver that re-runs init once the storage exists. isInitialized stays
        // false the whole time, so every gate that asks it (mic key, welcome screen)
        // keeps degrading correctly until the graph exists.
        if (!(c.getSystemService(Context.USER_SERVICE) as UserManager).isUserUnlocked) {
            if (!unlockReceiverArmed) {
                unlockReceiverArmed = true
                Log.i(TAG, "Direct-boot locked; deferring STT engine init until unlock")
                c.registerReceiver(
                    object : BroadcastReceiver() {
                        override fun onReceive(ctx: Context, intent: Intent) {
                            ctx.unregisterReceiver(this)
                            synchronized(this@BoyboardSpeech) {
                                unlockReceiverArmed = false
                            }
                            init(ctx)
                        }
                    },
                    IntentFilter(Intent.ACTION_USER_UNLOCKED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }
            return
        }
        initLocked(c)
    }

    /** The real graph build; only reachable once the device is unlocked. */
    @Synchronized
    private fun initLocked(c: Context) {
        if (initialized) return
        val dataStore = c.sttDataStore

        settings = SpeechSettings(dataStore)
        textProcSettings = DataStoreTextProcSettings(dataStore, settings)

        val smartTurn = SmartTurnModel(c)
        val hardware = AndroidPhoneHardware(c)
        val fetcher = UrlHttpFetcher()
        val filesDir = ModelFilesDir { c.filesDir }
        // engineManager is assigned below; release() only fires on file deletion
        // (long after init), so the nullable ref is safe here.
        val release = EngineRelease { engineId -> engineManager?.release(engineId) }

        installer = ModelInstaller(filesDir, fetcher, release)
        downloads = ModelDownloads(installer, DownloadKeepAlive { /* no-op, see class doc */ })
        calibrator = SpeedCalibrator(hardware, settings, installer)
        engineManager = SpeechEngineManager(c, installer, settings, smartTurn, hardware)

        initialized = true

        // Startup engine hygiene (upstream RemovedEngines, #45/#50): delete files of
        // engines that left the catalog, forget stored ids, and re-recommend when the
        // choice or recommendation is gone/outdated. Non-blocking; the speed probe runs
        // on the IO scope.
        scope.launch {
            cleanUpRemovedEngines(installer, settings, calibrator)
            ensureUsableEngineSelected()
        }
    }

    /**
     * Boyboard: guarantee a *usable* engine — at startup, and after the user
     * deletes an engine (Settings → Speech engine), so deleting the active
     * engine hands over to another installed one instead of failing. The
     * effective choice
     * (SpeechPrefs.activeEngine: the selected engine, else the recommended one,
     * else the catalog default) falls back to the catalog default —
     * parakeet-ultra — when nothing has been selected or recommended, and the
     * minimal Phase 2d download UI never selects what the user downloaded. That
     * default is not necessarily installed, so dictation failed with "No speech
     * model is installed." even with an engine on disk (engineFor() checks
     * installedModel(activeEngine.id) and emits the error unlogged).
     *
     * When the active engine has no files but an installed engine does, select
     * the installed one (catalog order, skipping developer-only engines so the
     * choice stays runnable with Developer engines off). No-op when the active
     * engine is installed or nothing is installed. selectedEngineId takes
     * precedence over any late recommendation in SttEngineCatalog.effective().
     */
    suspend fun ensureUsableEngineSelected() {
        val active = settings.current().activeEngine
        if (installer.installedModel(active.id) != null) return
        val installed = SttEngineCatalog.engines
            .firstOrNull { !it.developer && installer.installedModel(it.id) != null }
            ?: return
        settings.setSelectedEngine(installed.id)
        Log.i(TAG, "Active engine '${active.id}' is not installed; selected installed engine '${installed.id}'")
    }
}