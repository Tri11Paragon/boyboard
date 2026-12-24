package org.futo.inputmethod.latin.uix.settings.pages.boyboard

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.futo.inputmethod.latin.uix.settings.pages.typinghistory.TypingHistoryStore
import org.futo.inputmethod.latin.uix.settings.pages.typinghistory.TypingHistoryWord
import java.util.Locale

/**
 * The personal-word bias store (per Brett's rulings, 2026-12-23/24): a
 * sticky [BiasList] per active engine, fed from the typing history.
 *
 * Rules:
 *  - A word joins when its typed frequency is >= [BiasList.MIN_FREQUENCY]
 *    (>= 2), it isn't a single letter, and its charset is conservative
 *    ([BiasList.admits] — sherpa skips the WHOLE bias list on one OOV word).
 *  - Its boost score is computed once at join: 1.5 + (1 - 1/freq), frozen
 *    thereafter (frequency/recency keep updating; the score does not).
 *  - Membership is permanent — nothing is ever removed ("we've stopped
 *    typing it for now, maybe we speak it at some point"; dictation use
 *    doesn't feed this store, so decay would starve spoken words).
 *  - Selection for a session is the most recently used entries within the
 *    user's cap ([DEFAULT_CAP], user-configurable).
 *
 * One DataStore file (name kept aside from Marmalade's own), one key per
 * engine id — each engine's vocabulary tokenizes on its own, so lists
 * don't transfer across engines.
 */
object BiasListStore {
    private const val PREFS_NAME = "boyboard_bias_lists"

    private val Context.biasDataStore by preferencesDataStore(name = PREFS_NAME)

    /** The user's selection cap (how many entries a session biases); default [BiasList.DEFAULT_CAP]. */
    private val CAP = intPreferencesKey("bias_list_cap")

    /** "1" once the user turned biasing on. Off by default (opt-in, Brett). */
    private fun enabledKey(engineId: String) = stringPreferencesKey("bias_enabled_$engineId")
    private fun listKey(engineId: String) = stringPreferencesKey("bias_list_$engineId")

    /**
     * Records one typing: joins [word] at [frequency] (gated by
     * [BiasList.admits]) or refreshes its frequency/recency — score frozen
     * at join. Suspend; call from history writes, not the dictation path.
     */
    suspend fun recordEncounter(context: Context, engineId: String, word: String, frequency: Int, lastUsedSeconds: Long) {
        context.biasDataStore.edit { prefs ->
            val current = BiasList.fromJson(prefs[listKey(engineId)] ?: "")
            prefs[listKey(engineId)] = current.withEncountered(word, frequency, lastUsedSeconds).toJson()
        }
    }

    /** The raw JSON of the engine's sticky list (for the settings viewer). */
    suspend fun readListJson(context: Context, engineId: String): String =
        context.biasDataStore.data.first()[listKey(engineId)] ?: ""

    /** How many entries the engine's list holds (for the settings UI). */
    suspend fun entryCount(context: Context, engineId: String): Int {
        val prefs = context.biasDataStore.data.first()
        return BiasList.fromJson(prefs[listKey(engineId)] ?: "").entries.size
    }

    /** [isEnabled] as a suspend — for coroutines (settings UI on Dispatchers.IO). */
    suspend fun isEnabledSuspend(context: Context, engineId: String): Boolean =
        context.biasDataStore.data.first()[enabledKey(engineId)] == "1"

    /** [getCap] as a suspend. */
    suspend fun getCapSuspend(context: Context): Int =
        context.biasDataStore.data.first()[CAP] ?: BiasList.DEFAULT_CAP

    /**
     * The session's bias string for [engineId]: the sticky list's most
     * recent entries within the cap, encoded for sherpa — or null when the
     * feature is off or nothing qualifies. Blocking (DataStore read once);
     * called at session start, off the Compose machinery.
     */
    fun sessionHotwords(context: Context, engineId: String): String? {
        if (!isEnabled(context, engineId)) return null
        val prefs = kotlinx.coroutines.runBlocking {
            context.biasDataStore.data.first()
        }
        val list = BiasList.fromJson(prefs[listKey(engineId)] ?: "")
        val cap = prefs[CAP] ?: BiasList.DEFAULT_CAP
        val selected = list.select(cap)
        if (selected.isEmpty()) return null
        return BiasList.encode(selected)
    }

    /** Whether biasing is on for [engineId]; off by default (opt-in). */
    fun isEnabled(context: Context, engineId: String): Boolean {
        return kotlinx.coroutines.runBlocking {
            context.biasDataStore.data.first()[enabledKey(engineId)] == "1"
        }
    }

    /** Turns biasing on/off for [engineId]. */
    suspend fun setEnabled(context: Context, engineId: String, on: Boolean) {
        context.biasDataStore.edit { prefs ->
            prefs[enabledKey(engineId)] = if (on) "1" else "0"
        }
    }

    /** The user's cap for how many entries a session biases. */
    fun getCap(context: Context): Int {
        return kotlinx.coroutines.runBlocking {
            context.biasDataStore.data.first()[CAP] ?: BiasList.DEFAULT_CAP
        }
    }

    /** Sets the user's cap. */
    suspend fun setCap(context: Context, cap: Int) {
        context.biasDataStore.edit { prefs ->
            prefs[CAP] = cap.coerceIn(1, 200)
        }
    }

    /**
     * Feeds the typing history through [recordEncounter]'s gate — the bulk
     * catch-up that grows the sticky list ("the >=2 words added to the bias
     * list, then updated as the personal words change both in count and
     * bias"). Only PERSONAL words feed it (isDictionaryWord == false): words
     * the main dictionaries already know don't need biasing — the model
     * already knows them — and including them is what made the list balloon
     * past the words page's personal count. Locale overlap dedupes naturally:
     * the same word re-encounters and its highest count/timestamp win.
     * Words below the floor or outside the charset are skipped by
     * [BiasList.withEncountered] itself.
     */
    suspend fun syncFromTypingHistory(context: Context, engineId: String) {
        // Reconcile, not append: build the eligible set from the CURRENT
        // history (personal words only, deduped across locales) and rewrite
        // the list to exactly that set — entries that no longer qualify
        // (e.g. words later covered by a dictionary, or the dictionary words
        // + locale duplicates earlier builds wrongly stored) are DROPPED.
        // Pure append meant bad entries from old builds persisted forever.
        val seen = LinkedHashMap<String, TypingHistoryWord>()
        for (locale in TypingHistoryStore.listLocales(context)) {
            for (w in TypingHistoryStore.loadWords(context, locale).words) {
                if (w.isDictionaryWord) continue
                if (w.useCount == null || w.lastUsedSeconds == null) continue
                // Same admission gate as per-typing recording — the rebuild
                // must never be looser than withEncountered (this bypass is
                // exactly how single-letter words got in).
                if (!BiasList.admits(w.word, w.useCount)) continue
                seen.putIfAbsent(w.word.lowercase(), w)
            }
        }
        context.biasDataStore.edit { prefs ->
            prefs[listKey(engineId)] = BiasList(
                seen.values.map { w ->
                    BiasList.Entry(
                        word = w.word.trim(),
                        frequencyAtJoin = w.useCount!!,
                        score = BiasList.scoreFor(w.useCount!!),
                        lastUsed = w.lastUsedSeconds!!,
                    )
                },
            ).toJson()
        }
    }
}
