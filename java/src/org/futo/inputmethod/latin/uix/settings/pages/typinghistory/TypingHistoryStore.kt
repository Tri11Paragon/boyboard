package org.futo.inputmethod.latin.uix.settings.pages.typinghistory

import android.content.Context
import org.futo.inputmethod.engine.GlobalIMEMessage
import org.futo.inputmethod.engine.IMEMessage
import org.futo.inputmethod.latin.personalization.PersonalizationHelper
import org.futo.inputmethod.latin.spelling.TypingHistorySkipLog
import java.util.Locale

/**
 * One word in the keyboard's learned ("user history") dictionary.
 *
 * [lastUsedSeconds] is null when the dictionary entry carries no
 * historical info — the binary format only guarantees timestamps for
 * entries this build wrote, so the page shows "unknown" rather than
 * guessing.
 */
data class TypingHistoryWord(
    val word: String,
    val lastUsedSeconds: Long?,
)

/**
 * Data access for the typing history settings page (Boyboard).
 *
 * The learned dictionary is one binary dictionary per locale
 * (`UserHistoryDictionary.<locale>.dict` in filesDir). The page reads
 * and edits it through the same live instances the keyboard uses —
 * [PersonalizationHelper] caches them in-process and settings runs in
 * the IME process — so edits take effect for the keyboard immediately.
 *
 * Every function here does blocking dictionary/file work: call them
 * from a background dispatcher (the dictionary itself queues its
 * mutations on the keyboard executor).
 */
object TypingHistoryStore {
    private const val DICT_FILE_PREFIX = "UserHistoryDictionary."
    private const val DICT_FILE_SUFFIX = ".dict"

    /**
     * Locales that have a learned dictionary on disk, sorted by tag.
     * Cheap: a single directory listing.
     */
    fun listLocales(context: Context): List<Locale> {
        val files = context.filesDir?.listFiles() ?: return emptyList()
        return files.mapNotNull { file ->
            if (!file.isFile || !file.name.startsWith(DICT_FILE_PREFIX)) return@mapNotNull null
            val localeTag = file.name
                .removePrefix(DICT_FILE_PREFIX)
                .removeSuffix(DICT_FILE_SUFFIX)
            if (localeTag.isEmpty()) null else Locale.forLanguageTag(localeTag.replace('_', '-'))
        }.distinct().sortedBy { it.toString() }
    }

    /**
     * All words learned for [locale], most recently used first. The
     * enumeration goes through the dictionary's syncing API, which is
     * lock-protected and time-bounded — safe to call next to a live
     * keyboard.
     */
    fun loadWords(context: Context, locale: Locale): List<TypingHistoryWord> {
        val dict = PersonalizationHelper.getUserHistoryDictionary(context, locale, null)
        val properties = dict.getWordPropertiesForSyncing() ?: return emptyList()
        return properties.mapNotNull { prop ->
            if (prop == null) return@mapNotNull null
            val info = prop.mProbabilityInfo
            val timestamp = if (info != null && info.hasHistoricalInfo() && info.mTimestamp > 0) {
                info.mTimestamp.toLong()
            } else {
                null
            }
            TypingHistoryWord(prop.mWord, timestamp)
        }.sortedWith(
            compareByDescending<TypingHistoryWord> { it.lastUsedSeconds ?: 0L }
                .thenBy { it.word.lowercase() }
        )
    }

    /**
     * Removes [word] from [locale]'s learned dictionary and from the
     * skipped-words log — a word the user forgot should not keep a flag
     * pointing at it. The dictionary removal and the flush are queued on
     * the keyboard executor; the log edit is synchronous.
     */
    fun forgetWord(context: Context, locale: Locale, word: String) {
        ensureSkipLog(context)
        val dict = PersonalizationHelper.getUserHistoryDictionary(context, locale, null)
        dict.removeUnigramEntryDynamically(word)
        dict.asyncFlushBinaryDictionary()
        TypingHistorySkipLog.remove(word)
    }

    /**
     * Deletes every learned dictionary for every locale and asks a live
     * keyboard to rebuild its dictionary facilitator, so it drops its
     * in-memory copies. If the keyboard service is not running there is
     * no message collector; the emit is dropped harmlessly and the next
     * start reads the (now empty) files from disk.
     *
     * The skipped-words log is deliberately left alone: those words were
     * never learned, and the list has its own "forget flagged" action.
     */
    fun clearAll(context: Context) {
        PersonalizationHelper.removeAllUserHistoryDictionaries(context)
        GlobalIMEMessage.tryEmit(IMEMessage.ReloadResources)
    }

    /**
     * Removes every word in the skipped-words log from every learned
     * dictionary — the backfilled near-misspellings are in there; words
     * the gate blocked were never learned, so removal is a no-op for
     * them — then clears the log.
     */
    fun forgetFlagged(context: Context) {
        ensureSkipLog(context)
        val skipped = TypingHistorySkipLog.getAll()
        for (locale in listLocales(context)) {
            val dict = PersonalizationHelper.getUserHistoryDictionary(context, locale, null)
            for (entry in skipped) {
                dict.removeUnigramEntryDynamically(entry.word)
            }
            dict.asyncFlushBinaryDictionary()
        }
        TypingHistorySkipLog.clear()
    }

    /**
     * The skip log is normally initialized by the keyboard service;
     * settings can open before that happens, so make sure it is loaded
     * (idempotent per directory) before touching it here.
     */
    private fun ensureSkipLog(context: Context) {
        TypingHistorySkipLog.init(context.filesDir)
    }
}
