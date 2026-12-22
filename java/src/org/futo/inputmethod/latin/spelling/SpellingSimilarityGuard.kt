/*
 * Copyright (C) 2026 The Boyboard project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.futo.inputmethod.latin.spelling

import java.util.Locale

/**
 * Boyboard: detects words that are likely misspellings of common dictionary words.
 *
 * Used by the typing-history misspelling gate in [org.futo.inputmethod.latin.DictionaryFacilitatorImpl]:
 * when a committed word is known to no dictionary other than the user-history
 * dictionary, and sits within one Damerau-Levenshtein edit (one deletion, one
 * transposition, or one substitution) of a *common* main-dictionary word, the
 * word is treated as a likely misspelling and is not learned. The same check
 * powers the one-shot backfill that flags pre-existing history entries, and the
 * "Typing history" settings page.
 *
 * Design notes:
 * - Distance 1 only (v1). Distance 2 produces too many false positives on
 *   genuine neologisms ("boyboard" is 5 edits from "board", but e.g. a 2-edit
 *   miss from a real word is indistinguishable from many real words).
 * - The frequency threshold on the *matched* dictionary word is what protects
 *   real new words: "qwen" is 1 edit from "wen"/"gwen", but those are rare, so
 *   nothing common is close enough to block it. "recieve" is 1 edit from the
 *   very common "receive", so it is blocked.
 * - Insertion typos (typed word = dictionary word + extra letter) are covered
 *   from the typed side by the deletion neighbors: e.g. "comitted" has
 *   "omitted"/"committd"-style deletion neighbors; whatever common word it
 *   lands near, blocking is the right outcome for a misspelling.
 * - Substitution neighbors use a-z only (v1). Deletion and transposition
 *   neighbors are script-agnostic; non-Latin substitution typos are not
 *   detected, which is an accepted limitation.
 * - Pure JVM logic: no Android imports, so it is unit-testable off-device.
 */
object SpellingSimilarityGuard {

    /**
     * A matched dictionary word must have a frequency of at least this value to
     * count as "common" (i.e. as the word the user probably meant to type).
     *
     * Calibration note: 140 matches the existing in-codebase judgement of a
     * "popular" main-dictionary word
     * (DictionaryFacilitatorImpl.CAPITALIZED_FORM_MAX_PROBABILITY_FOR_INSERT).
     * The gate logs every block with the matched frequency so the constant can
     * be calibrated against real usage; adjust here, not per-call-site.
     */
    const val MIN_COMMON_FREQUENCY = 140

    /** Maximum edit distance considered a "close spelling" (v1: 1). */
    const val MAX_DISTANCE = 1

    /**
     * Provides dictionary frequencies for candidate words. Implementations
     * return [NOT_A_PROBABILITY] (or any value <= 0) for words the dictionary
     * does not know.
     */
    fun interface WordFrequencyLookup {
        fun getFrequency(word: String): Int
    }

    /**
     * A dictionary word close in spelling to [word].
     *
     * @param word the matching dictionary word.
     * @param distance the edit distance from [word] (always [MAX_DISTANCE] in v1).
     * @param frequency the dictionary frequency of [word].
     */
    class CloseMatch(
        val word: String,
        val distance: Int,
        val frequency: Int,
    )

    /**
     * Returns the most frequent common dictionary word within
     * [MAX_DISTANCE] edits of [word], or null if there is none (or if every
     * close word is too rare to be "what the user meant").
     *
     * Capitalization is ignored: if the dictionary knows [word] with different
     * capitalization (e.g. "received" for "Received"), then [word] is
     * correctly spelled — just capitalized differently — and null is returned
     * even if some unrelated common word sits one edit away. Auto-capitalized
     * sentence-start words must not be mistaken for misspellings.
     *
     * [word] is expected to be a single word (no whitespace); the caller
     * (addToUserHistory) splits multi-word suggestions before learning.
     */
    @JvmStatic
    fun findCloseMatch(
        word: String,
        lookup: WordFrequencyLookup,
        minFrequency: Int = MIN_COMMON_FREQUENCY,
    ): CloseMatch? {
        if (word.isBlank() || word.any { it.isWhitespace() }) return null

        val seen = HashSet<String>()
        var best: CloseMatch? = null
        // Set when the dictionary knows a capitalization variant of [word]
        // (e.g. word "Received" and neighbor "received"). A word that differs
        // from a dictionary word only by capitalization is correctly spelled,
        // so it must never be treated as a misspelling.
        var isCapitalizationVariantOfKnownWord = false

        fun consider(candidates: Iterable<String>) {
            for (candidate in candidates) {
                if (candidate.isEmpty() || !seen.add(candidate)) continue
                val frequency = lookup.getFrequency(candidate)
                if (candidate.equals(word, ignoreCase = true)) {
                    // Same letters, different capitalization: not a
                    // misspelling signal, but its dictionary presence tells us
                    // the typed word is just a case variant of a real word.
                    if (frequency > 0) isCapitalizationVariantOfKnownWord = true
                    continue
                }
                if (frequency >= minFrequency) {
                    val current = best
                    if (current == null || frequency > current.frequency) {
                        best = CloseMatch(candidate, MAX_DISTANCE, frequency)
                    }
                }
            }
        }

        consider(editDistanceOneNeighbors(word))
        val lowerCased = word.lowercase(Locale.ROOT)
        if (lowerCased != word) {
            // Committed words are usually normalized, but auto-capitalized
            // words arrive with an uppercase first code point; checking the
            // lower-cased form keeps "Teh" -> "the" working.
            consider(editDistanceOneNeighbors(lowerCased))
        }

        if (isCapitalizationVariantOfKnownWord) return null
        return best
    }

    /**
     * All strings within one Damerau-Levenshtein edit of [word]: deletions,
     * adjacent transpositions, and a-z substitutions. Code-point safe (never
     * splits surrogate pairs). The original word is not included.
     */
    @JvmStatic
    fun editDistanceOneNeighbors(word: String): List<String> {
        val codePoints = word.codePoints().toArray()
        val length = codePoints.size
        val result = LinkedHashSet<String>()
        if (length == 0) return emptyList()

        // Deletions (also catches "typed word = dictionary word + extra letter"
        // from the typed side, e.g. comitted -> omitted/coitted family).
        if (length > 1) {
            for (i in 0 until length) {
                result.add(
                    buildString(length - 1) {
                        append(String(codePoints, 0, i))
                        append(String(codePoints, i + 1, length - i - 1))
                    }
                )
            }
        }

        // Adjacent transpositions (teh -> the).
        for (i in 0 until length - 1) {
            val swapped = codePoints.copyOf()
            val temporary = swapped[i]
            swapped[i] = swapped[i + 1]
            swapped[i + 1] = temporary
            result.add(String(swapped, 0, swapped.size))
        }

        // Substitutions over a-z (recieve -> receive).
        for (i in 0 until length) {
            val original = codePoints[i]
            for (replacement in 'a'.code..'z'.code) {
                if (original == replacement) continue
                val substituted = codePoints.copyOf()
                substituted[i] = replacement
                result.add(String(substituted, 0, substituted.size))
            }
        }

        return result.toList()
    }
}