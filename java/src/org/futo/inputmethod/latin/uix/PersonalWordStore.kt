package org.futo.inputmethod.latin.uix

import android.content.Context
import java.util.Locale

/**
 * Boyboard: single owner of the fork's personal-word ("keep forever") conventions.
 *
 * Three call sites used to hand-build `PersonalWord(word, ..., frequency = 250, ...)` and
 * re-derive the kept-set; this object is the one place that knows the frequency convention
 * and how membership is checked. Storage stays [UserDictionaryIO] (upstream, never forked):
 * bulk paths — settings import/export, the Japanese dictionary, the personal-dictionary
 * page list — keep using it directly; this wrapper is for single-word keep semantics.
 *
 * Locale-driven by design: callers pass the locale they mean (the typing-history word list
 * keeps for its list locale; the personal-dictionary dialog keeps for whatever the dialog
 * holds). Null locale = all languages.
 */
object PersonalWordStore {

    /** Frequency convention for kept personal words (FUTO's user-added value). */
    const val KEEP_FREQUENCY = 250

    /**
     * The canonical prefilled entry for [word]: kept frequency, no shortcut unless given,
     * optional locale (null = all languages). The prefilled personal-dictionary dialog and
     * the typing-history keep paths both assemble through this.
     */
    fun newPersonalWord(
        word: String,
        shortcut: String? = null,
        locale: Locale? = null,
    ): PersonalWord = PersonalWord(
        word = word,
        frequency = KEEP_FREQUENCY,
        locale = locale?.toString(),
        appId = 0,
        shortcut = shortcut,
    )

    /**
     * Words currently in the personal dictionary (exact stored strings). One resolver
     * query — row lists use this per refresh, not [isKept] per row.
     */
    fun keptWordSet(context: Context): Set<String> =
        UserDictionaryIO(context).get().map { it.word }.toSet()

    /** True when [word] has a personal-dictionary entry. */
    fun isKept(context: Context, word: String): Boolean = keptWordSet(context).contains(word)
}
