package org.futo.inputmethod.latin.uix.settings.pages.typinghistory

import android.content.Context
import android.util.Log
import org.futo.inputmethod.engine.GlobalIMEMessage
import org.futo.inputmethod.engine.IMEMessage
import org.futo.inputmethod.latin.BuildConfig
import org.futo.inputmethod.latin.Dictionary
import org.futo.inputmethod.latin.DictionaryCollection
import org.futo.inputmethod.latin.DictionaryFactory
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
 *
 * [useCount] is how many times the word was typed (the count the
 * personalization dictionary records per entry and decays over time —
 * approximate by design). Null when the entry carries no count.
 *
 * [isDictionaryWord] is true when the word is already known to the main
 * dictionaries for its locale (including as a lowercase variant). Such
 * words are the frequency-adaptation data — the keyboard keeps learning
 * them so words you type often outrank dictionary alternatives — but the
 * page defaults to hiding them so personal words stand out.
 */
data class TypingHistoryWord(
    val word: String,
    val lastUsedSeconds: Long?,
    val useCount: Int? = null,
    val isDictionaryWord: Boolean = false,
)

/**
 * A loaded word list plus the totals the screens display. Personal words
 * are the ones NOT known to the main dictionaries — the interesting part
 * of "what has my keyboard learned about me".
 *
 * [classificationAvailable] is false when the main dictionary could not
 * be opened (e.g. assets missing); then every word is treated as personal
 * and the UI should say so instead of implying the split is real.
 * [scanTimedOut] is true when the dictionary scan itself did not finish —
 * distinct from a genuinely empty dictionary.
 */
data class TypingHistoryWordList(
    val words: List<TypingHistoryWord>,
    val personalCount: Int,
    val dictionaryCount: Int,
    val classificationAvailable: Boolean,
    val scanTimedOut: Boolean,
)

/**
 * Sort orders for the word list, in the order the words screen displays
 * them ([USES] first — it is the default). [RECENT] is the canonical order
 * [TypingHistoryStore.loadWords] returns; the words screen re-sorts the
 * loaded list for the other modes (sorting in the UI keeps switching
 * instant — no re-scan or re-classification).
 */
enum class TypingHistorySortMode {
    /** Highest stored use count first; words without a count last, ties break alphabetically. */
    USES,
    /** Most recently used first; ties break alphabetically. */
    RECENT,
    /** Alphabetical, case-insensitive. */
    ALPHABETICAL,
}

/**
 * Sorts a copy of this list by [mode]. Stored counts and timestamps decay
 * over time, so USES/RECENT order reflects recent behavior, not a lifetime
 * ranking; words with no stored count sort as zero.
 */
fun List<TypingHistoryWord>.sortedByMode(mode: TypingHistorySortMode): List<TypingHistoryWord> =
    when (mode) {
        TypingHistorySortMode.USES ->
            sortedWith(
                compareByDescending<TypingHistoryWord> { it.useCount ?: 0 }
                    .thenBy { it.word.lowercase() }
            )
        TypingHistorySortMode.RECENT ->
            sortedWith(
                compareByDescending<TypingHistoryWord> { it.lastUsedSeconds ?: 0L }
                    .thenBy { it.word.lowercase() }
            )
        TypingHistorySortMode.ALPHABETICAL ->
            sortedBy { it.word.lowercase() }
    }

/** Per-locale totals for the parent page's word-count lines. */
data class TypingHistoryLocaleSummary(
    val locale: Locale,
    val totalWords: Int,
    val personalWords: Int,
    val classificationAvailable: Boolean,
)

/**
 * True when [word] is already a dictionary word: known as-is, or known
 * in lowercase (the main dictionaries store lowercase, and capitalized
 * entries like "Received" must not be counted as personal). [freqLookup]
 * is a main-dictionary frequency query returning
 * [Dictionary.NOT_A_PROBABILITY] for unknown words. Pure so it can be
 * unit-tested without a dictionary on disk.
 */
fun isDictionaryKnownWord(word: String, freqLookup: (String) -> Int): Boolean {
    if (freqLookup(word) != Dictionary.NOT_A_PROBABILITY) return true
    val lower = word.lowercase()
    return lower != word && freqLookup(lower) != Dictionary.NOT_A_PROBABILITY
}

/**
 * Answers "is this word already in the main dictionaries" for one locale
 * by opening the same read-only dictionary collection the keyboard's
 * dictionary facilitator builds ([DictionaryFactory.createMainDictionaryFromManager],
 * which covers built-in assets and user-installed custom dictionaries).
 * Hold one per background load and [close] it — the collection mmaps the
 * dictionary files.
 */
internal class DictionaryKnownChecker(context: Context, locale: Locale) : AutoCloseable {
    private val collection: DictionaryCollection =
        DictionaryFactory.createMainDictionaryFromManager(context, locale)

    /**
     * False when no main dictionary could be opened for this locale
     * (empty collection — no assets, no custom dict). Distinguishes "the
     * word is not in the dictionary" from "we had no dictionary to ask",
     * which the page must not present as a personal/dictionary split.
     */
    val hasDictionary: Boolean
        get() = collection.isInitialized

    fun isKnown(word: String): Boolean =
        isDictionaryKnownWord(word) { collection.getFrequency(it) }

    override fun close() {
        collection.close()
    }
}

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
     * Display form of a stored token. Whitespace-only entries (the learned
     * blank token) render as an open-box placeholder instead of an
     * invisible string; the stored bytes are untouched, so [forgetWord]
     * removes exactly what is in the dictionary and row taps prefill the
     * personal-dictionary dialog with the real string.
     */
    fun displayWord(stored: String): String =
        if (stored.isBlank()) "\u2423" else stored

    /**
     * Blank stored tokens (empty string / whitespace-only) are dictionary
     * bookkeeping — the beginning-of-sentence node and pre-guard empty
     * entries — not learned vocabulary: they can never surface as
     * suggestions and cannot be deleted individually (the remove API
     * refuses empty strings). They are therefore excluded from every list
     * and count the page shows instead of being displayed as junk rows.
     */
    fun isDisplayableWord(stored: String): Boolean = stored.isNotBlank()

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
     * All words learned for [locale], classified, in [TypingHistorySortMode.RECENT]
     * order (the words screen re-sorts for the other modes). The enumeration
     * goes through the dictionary's syncing API, which is lock-protected and
     * time-bounded — safe to call next to a live keyboard.
     */
    fun loadWords(context: Context, locale: Locale): TypingHistoryWordList {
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
            return TypingHistoryWordList(
                words = emptyList(), personalCount = 0, dictionaryCount = 0,
                classificationAvailable = false, scanTimedOut = true,
            )
        }
        val classified = ArrayList<TypingHistoryWord>(properties.size)
        var personal = 0
        var blankSkipped = 0
        var dictionaryOpened = false
        DictionaryKnownChecker(context, locale).use { checker ->
            dictionaryOpened = checker.hasDictionary
            for (prop in properties) {
                if (prop == null) continue
                if (!isDisplayableWord(prop.mWord)) {
                    blankSkipped++
                    continue
                }
                val info = prop.mProbabilityInfo
                val timestamp = if (info != null && info.hasHistoricalInfo() && info.mTimestamp > 0) {
                    info.mTimestamp.toLong()
                } else {
                    null
                }
                val useCount = if (info != null && info.hasHistoricalInfo() && info.mCount > 0) {
                    info.mCount
                } else {
                    null
                }
                val known = checker.isKnown(prop.mWord)
                if (!known) personal++
                classified.add(TypingHistoryWord(prop.mWord, timestamp, useCount, known))
            }
        }
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "loadWords: $locale has ${properties.size} learned words " +
                    "(${properties.size - personal} dictionary, $personal personal" +
                    (if (blankSkipped > 0) ", $blankSkipped blank bookkeeping hidden" else "") + ")")
        }
        classified.sortWith(
            compareByDescending<TypingHistoryWord> { it.lastUsedSeconds ?: 0L }
                .thenBy { it.word.lowercase() }
        )
        return TypingHistoryWordList(
            words = classified,
            personalCount = personal,
            dictionaryCount = classified.size - personal,
            // Direct evidence, not arithmetic: whether the main-dictionary
            // collection actually opened. (A count-equality proxy broke when
            // blank entries started being filtered — one hidden entry made a
            // working classification look unavailable.)
            classificationAvailable = dictionaryOpened,
            scanTimedOut = false,
        )
    }

    /**
     * Per-locale learned-word totals for the parent page: total entries in
     * the learned dictionary and how many are personal (not known to the
     * main dictionaries). Blocking — call from a background dispatcher.
     */
    fun localeSummaries(context: Context): List<TypingHistoryLocaleSummary> {
        val summaries = mutableListOf<TypingHistoryLocaleSummary>()
        for (locale in listLocales(context)) {
            val dict = PersonalizationHelper.getUserHistoryDictionary(context, locale, null)
            val properties = dict.getAllWordProperties(WORD_SCAN_TIMEOUT_MS)
            if (properties == null) {
                Log.w(TAG, "localeSummaries: scan timed out for $locale")
                summaries.add(TypingHistoryLocaleSummary(locale, 0, 0, false))
                continue
            }
            var personal = 0
            var total = 0
            var dictionaryOpened = true
            DictionaryKnownChecker(context, locale).use { checker ->
                dictionaryOpened = checker.hasDictionary
                for (prop in properties) {
                    if (prop == null || !isDisplayableWord(prop.mWord)) continue
                    total++
                    if (!checker.isKnown(prop.mWord)) personal++
                }
            }
            summaries.add(
                TypingHistoryLocaleSummary(locale, total, personal, dictionaryOpened)
            )
        }
        return summaries
    }

    /**
     * Forgets [word] from [locale]'s learned dictionary and drops it from
     * the skipped-words log. Suspending: the blank-token path must scan
     * the dictionary, so call from a background dispatcher (the removals
     * themselves are queued on the keyboard executor).
     *
     * Blank tokens (whitespace-only — they render as ␣) are removed by
     * ENUMERATION, not by guessing bytes: the stored token may be any
     * whitespace character (tab, ideographic space, U+2000 family — all
     * render identically), and the native remove matches code points
     * exactly, so a guessed variant silently removes nothing (observed on
     * device: a blank entry that survived its X). Scanning finds the real
     * stored strings — the same scan that lists them — and removes every
     * blank entry by its exact bytes. All blank entries go together: they
     * are indistinguishable junk by definition.
     */
    suspend fun forgetWord(context: Context, locale: Locale, word: String) {
        ensureSkipLog(context)
        val dict = PersonalizationHelper.getUserHistoryDictionary(context, locale, null)
        if (word.isBlank()) {
            // On device this fires with len=0: the entry is an EMPTY STRING,
            // and BinaryDictionary.removeUnigramEntry refuses empty strings
            // (TextUtils.isEmpty guard) — it cannot be deleted individually.
            // It is dictionary bookkeeping (the beginning-of-sentence node
            // and/or an empty entry written before the non-word token guard
            // existed), not learned vocabulary: it can never surface as a
            // suggestion. It is filtered from every list and count below;
            // the only physical eraser is Clear typing history, which is not
            // worth losing the real learned words over.
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "forgetWord: blank entry is not removable " +
                        "(empty-string unigram; len=${word.length})")
            }
            TypingHistorySkipLog.remove(word)
            return
        } else {
            dict.removeUnigramEntryDynamically(word)
        }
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
