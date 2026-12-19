package app.marmalade.stt.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** [SpeechSettings] over a real DataStore in a temp file. */
class SpeechSettingsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val store by lazy {
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(tmp.root, "s.preferences_pb") })
    }
    private val settings by lazy { SpeechSettings(store) }

    @After
    fun close() = scope.cancel()

    @Test
    fun `keep engine ready is off by default (42)`() = runBlocking {
        assertFalse(SpeechPrefs().keepModelLoaded)
        assertFalse(settings.current().keepModelLoaded)
    }

    @Test
    fun `keep engine ready that someone turned on stays on`() = runBlocking {
        store.edit { it[booleanPreferencesKey("speech_keep_model_loaded")] = true }
        assertTrue(settings.current().keepModelLoaded)
    }

    @Test
    fun `keep engine ready saves both ways`() = runBlocking {
        settings.setKeepModelLoaded(true)
        assertTrue(settings.current().keepModelLoaded)
        settings.setKeepModelLoaded(false)
        assertFalse(settings.current().keepModelLoaded)
    }

    @Test
    fun `linger minutes defaults to one and saves both ways (91)`() = runBlocking {
        assertEquals(SpeechPrefs.DEFAULT_LINGER_MINUTES, SpeechPrefs().lingerMinutes)
        assertEquals(SpeechPrefs.DEFAULT_LINGER_MINUTES, settings.current().lingerMinutes)
        settings.setLingerMinutes(5)
        assertEquals(5, settings.current().lingerMinutes)
        settings.setLingerMinutes(SpeechPrefs.MIN_LINGER_MINUTES)
        assertEquals(0, settings.current().lingerMinutes)
    }

    @Test
    fun `a stored linger minutes outside the slider range reads back clamped`() = runBlocking {
        store.edit { it[intPreferencesKey("speech_linger_minutes")] = 999 }
        assertEquals(SpeechPrefs.MAX_LINGER_MINUTES, settings.current().lingerMinutes)
    }
}
