package org.futo.inputmethod.latin.uix.settings.pages.boyboard

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The sticky personal-word bias list: the words sherpa contextual biasing
 * nudges dictation toward (decisions recorded 2026-12-23/24 with Brett).
 *
 * Words join from the typing history once they pass the admission gate
 * ([admits]): frequency at least [MIN_FREQUENCY] (Brett: >= 2 — "we know
 * for sure it wasn't some fluke word"), not a single letter, and a
 * conservative charset. The charset gate is mandatory, not cosmetic: in
 * sherpa's EncodeBase one token outside the model's vocabulary marks the
 * whole hotwords string as OOV and *the entire bias list is skipped for
 * the session* (the recognizer logs and moves on).
 *
 * Each entry's boost score tracks its current frequency ([scoreFor]:
 * 1.5 + (1 - 1/freq)) — strictly monotonic with diminishing returns
 * (band 2.0 .. 2.5), always at or above sherpa's own 1.5 default, so a
 * fresh word still gets a real boost and a heavily-typed word approaches
 * 2.5. Recomputed on every encounter so a word's boost follows its use.
 *
 * Membership is permanent — no removal (Brett: "although we've stopped
 * typing it for now, maybe we speak it at some point", and dictation use
 * doesn't feed the typing store that would drive the decay). What changes
 * per session is only *selection*: the most recently used entries up to
 * the cap ([DEFAULT_CAP], user-configurable in Settings) are the ones
 * encoded into the session's hotwords string ([encode]).
 *
 * The store is per active engine (each engine's vocabulary tokenizes on
 * its own; scores don't transfer across engines) — persistence lives in
 * the app layer as JSON via [toJson]/[fromJson], keyed by engine id.
 */
@Serializable
data class BiasList(val entries: List<Entry> = emptyList()) {
    /** One sticky entry. [score] tracks [frequencyAtJoin] (recomputed each encounter). */
    @Serializable
    data class Entry(
        val word: String,
        val frequencyAtJoin: Int,
        val score: Float,
        /** Last-used timestamp (epoch seconds), driving selection within the cap. */
        val lastUsed: Long,
    )

    /**
     * Records an encounter. A word below the floor stays out; one crossing
     * it joins; an existing entry refreshes frequency, score (recomputed
     * from the CURRENT frequency — 1.5 + (1 - 1/freq) tracks growth) and
     * lastUsed. Words failing [admits] are ignored.
     */
    fun withEncountered(word: String, frequency: Int, lastUsed: Long): BiasList {
        if (!admits(word, frequency)) return this
        val w = word.trim()
        val existing = entries.firstOrNull { it.word == w }
        return if (existing == null) {
            BiasList(entries + Entry(word = w, frequencyAtJoin = frequency, score = scoreFor(frequency), lastUsed = lastUsed))
        } else {
            BiasList(
                entries - existing + existing.copy(
                    frequencyAtJoin = frequency,
                    score = scoreFor(frequency),
                    lastUsed = lastUsed,
                ),
            )
        }
    }

    /**
     * The session's bias entries: most recently used first, up to [cap]
     * ([DEFAULT_CAP] when null). Selection is dynamic; membership is not —
     * nothing is removed from the list here.
     */
    fun select(cap: Int? = null): List<Entry> {
        val n = (cap ?: DEFAULT_CAP).coerceAtLeast(0)
        return entries.sortedByDescending { it.lastUsed }.take(n)
    }

    /** JSON for the app-layer per-engine store. */
    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        /** Minimum typing frequency for a word to join the list (Brett: >= 2). */
        const val MIN_FREQUENCY = 2

        /** sherpa's own default boost; our scores are 1.5 + (1 - 1/freq). */
        const val SCORE_BASE = 1.5f

        /** Entries selected per session unless the user raises or lowers the cap. */
        const val DEFAULT_CAP = 25

        private val json = Json { ignoreUnknownKeys = true }

        /** The empty list. */
        val empty = BiasList()

        /**
         * Admission gate: [MIN_FREQUENCY] typings, more than one letter, and
         * only ASCII letters, digits, apostrophes and hyphens — what every
         * shipped engine's tokens.txt safely encodes. Anything else (accents,
         * punctuation, spaces, emoji) stays out so one odd word can never
         * OOV the whole list.
         */
        fun admits(word: String, frequency: Int): Boolean {
            if (frequency < MIN_FREQUENCY) return false
            val w = word.trim()
            if (w.length < 2) return false
            return w.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '\'' || it == '-' }
        }

        /** 1.5 + (1 - 1/freq): 2.0 at the floor, asymptote 2.5 (Brett's function). */
        fun scoreFor(frequency: Int): Float = SCORE_BASE + 1f - 1f / frequency

        /** Sherpa hotwords string for [selected] entries: "word :score" lines. */
        fun encode(selected: List<Entry>): String =
            selected.joinToString("\n") { e -> "${e.word} :${e.score}" }

        /** Restores [toJson]'s JSON; any failure yields the empty list. */
        fun fromJson(data: String): BiasList = fromJsonOrNull(data) ?: empty

        /** As [fromJson], but null when [data] isn't a serialized list at all. */
        fun fromJsonOrNull(data: String): BiasList? {
            if (data.isBlank()) return null
            return try {
                json.decodeFromString(serializer(), data)
            } catch (e: Exception) {
                null
            }
        }
    }
}
