package org.futo.inputmethod.latin.uix.settings.pages.typinghistory

import android.content.Context
import android.util.Log
import org.futo.inputmethod.engine.GlobalIMEMessage
import org.futo.inputmethod.engine.IMEMessage
import org.futo.inputmethod.latin.BuildConfig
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
 * The learned dictionary is one binary dictionary per locale, stored at
 * `UserHistoryDictionary.<locale>.dict` in filesDir. On this build the
 * binary dictionary format stores its data as a **directory of record
 * files** (not a single file) — see `BinaryDictionaryUtils.renameDict`,
 * which handles both forms — so on-disk entries are matched by NAME
 * only, never with `isFile`. The page reads and edits the dictionary
 * through the same live instances the keyboard uses —
 * [PersonalizationHelper] caches them in-process and settings runs in
 * the IME process — so edits take effect for the keyboard immediately.
 *
 * Every function here does blocking dictionary/file work: call them
 * from a background dispatcher (the dictionary itself queues its
 * mutations on the keyboard executor).
 */
object TypingHistoryStore {
    private const val TAG = "TypingHistory"
    private const val DICT_FILE_PREFIX = "UserHistoryDictionary."
    private const val DICT_FILE_SUFFIX = ".dict"

    /**
     * How long to wait for a full dictionary scan. The syncing API gives up
     * after 100ms, which a week's worth of learned words easily exceeds —
     * that silent give-up is what made the page look empty. This bound only
     * bites pathologically large dictionaries; normal scans finish in
     * milliseconds and return immediately.
     */
    private const val WORD_SCAN_TIMEOUT_MS = 10_000L

    /**
     * Extracts the locale from a learned-dictionary entry name
     * (`UserHistoryDictionary.<locale>.dict`), or null when the name is
     * not one. Name-only: the on-disk entry may be a single file OR a
     * directory of record files (this build's binary format writes the
     * directory form). The `.dict` suffix is required so transient
     * migration artifacts (`.dict.migrate`, `.dict.migrating`) never
     * appear as languages on the page.
     */
    fun dictLocaleFromName(fileName: String): Locale? {
        if (!fileName.startsWith(DICT_FILE_PREFIX)) return null
        if (!fileName.endsWith(DICT_FILE_SUFFIX)) return null
        val localeTag = fileName
            .removePrefix(DICT_FILE_PREFIX)
            .removeSuffix(DICT_FILE_SUFFIX)
        if (localeTag.isEmpty()) return null
        return Locale.forLanguageTag(localeTag.replace('_', '-'))
    }

    /**
     * Locales that have a learned dictionary on disk, sorted by tag.
     * Cheap: a single directory listing.
     */
    fun listLocales(context: Context): List<Locale> {
        val filesDir = context.filesDir
        if (filesDir == null) {
            Log.w(TAG, "listLocales: filesDir is null (direct boot locked?)")
            return emptyList()
        }
        val allFiles = filesDir.listFiles()
        if (allFiles == null) {
            Log.w(TAG, "listLocales: listFiles() returned null for ${filesDir.absolutePath}")
            return emptyList()
        }
        // Boyboard diagnostic (debug builds only): dump the whole directory so
        // logcat shows exactly what the keyboard has written and where — not
        // just the subset matching the history-dictionary naming.
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "listLocales: filesDir=${filesDir.absolutePath} (${allFiles.size} entries): " +
                    allFiles.joinToString(", ") { it.name + "/" + it.length() })
        }
        // Name-based match only — the entry is frequently a DIRECTORY
        // (multi-record binary dictionary format), not a regular file.
        val locales = allFiles.mapNotNull { file -> dictLocaleFromName(file.name) }
            .distinct().sortedBy { it.toString() }
        Log.d(TAG, "listLocales: found ${locales.size} learned dictionaries: $locales")
        return locales
    }

    /**
     * All words learned for [locale], most recently used first. The
     * enumeration goes through the dictionary's syncing API, which is
     * lock-protected and time-bounded — safe to call next to a live
     * keyboard.
     */
    fun loadWords(context: Context, locale: Locale): List<TypingHistoryWord> {
        val dict = PersonalizationHelper.getUserHistoryDictionary(context, locale, null)
        // Boyboard diagnostic (debug builds only): which file on disk does this
        // dictionary correspond to, and does that file actually exist?
        if (BuildConfig.DEBUG) {
            val dir = context.filesDir
            val expected = if (dir != null) {
                java.io.File(dir, DICT_FILE_PREFIX + locale.toString() + DICT_FILE_SUFFIX)
            } else {
                null
            }
            Log.d(TAG, "loadWords: $locale -> ${expected?.absolutePath} " +
                    "exists=${expected?.exists()} isFile=${expected?.isFile} " +
                    "isDirectory=${expected?.isDirectory}")
        }
        // Generous timeout + explicit null handling: a full scan of a large
        // learned dictionary can take well over the 100ms the syncing API
        // allows, and giving up that early is what made the page look empty.
        // A null result means the scan did not finish; log it loudly so it is
        // never a silent "nothing learned".
        val properties = dict.getAllWordProperties(WORD_SCAN_TIMEOUT_MS)
        if (properties == null) {
            Log.w(TAG, "loadWords: scan timed out for $locale after ${WORD_SCAN_TIMEOUT_MS}ms")
            return emptyList()
        }
        Log.d(TAG, "loadWords: $locale has ${properties.size} learned words")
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
