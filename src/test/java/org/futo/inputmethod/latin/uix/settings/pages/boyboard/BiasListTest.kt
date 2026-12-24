package org.futo.inputmethod.latin.uix.settings.pages.boyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for [BiasList] — the sticky personal-word bias list feeding sherpa
 * contextual biasing (decisions recorded 2026-12-23/24 with Brett):
 *
 *  - words join at frequency >= [BiasList.MIN_FREQUENCY] (Brett: >= 2)
 *  - score = 1.5 + (1 - 1/freq) on the CURRENT frequency, diminishing returns
 *  - single letters excluded, conservative charset (sherpa OOV kills the
 *    whole bias list for the session — one bad word must not poison it)
 *  - no removal: membership is permanent, selection is dynamic
 *  - the session's bias string is the most-recently-used [BiasList.DEFAULT_CAP]
 *    entries (cap user-configurable)
 */
class BiasListTest {

    private fun entry(word: String, freq: Int, lastUsed: Long) =
        BiasList.Entry(word = word, frequencyAtJoin = freq, score = BiasList.scoreFor(freq), lastUsed = lastUsed)

    // ---- admission ----

    @Test
    fun `words below the frequency floor are not admitted`() {
        assertTrue(BiasList.admits(word = "kubernetes", frequency = 2))
        assertFalse(BiasList.admits(word = "kubernetes", frequency = 1))
        assertFalse(BiasList.admits(word = "kubernetes", frequency = 0))
    }

    @Test
    fun `single letters are never admitted`() {
        assertFalse(BiasList.admits(word = "a", frequency = 9))
        assertFalse(BiasList.admits(word = "I", frequency = 9))
    }

    @Test
    fun `words with characters outside the conservative charset are not admitted`() {
        assertFalse(BiasList.admits(word = "café", frequency = 9)) // é not in the gate
        assertFalse(BiasList.admits(word = "btw)", frequency = 9)) // punctuation
        assertFalse(BiasList.admits(word = "multi word", frequency = 9)) // space
        assertTrue(BiasList.admits(word = "Kubernetes", frequency = 9))
        assertTrue(BiasList.admits(word = "workflow3", frequency = 9))
    }

    @Test
    fun `blank words are not admitted`() {
        assertFalse(BiasList.admits(word = "", frequency = 9))
        assertFalse(BiasList.admits(word = "   ", frequency = 9))
    }

    // ---- score ----

    @Test
    fun `score is 1_5 plus 1 minus 1 over frequency`() {
        assertEquals(2.0f, BiasList.scoreFor(2), 1e-6f)
        assertEquals(1.5f + (1f - 1f / 3f), BiasList.scoreFor(3), 1e-6f)
        assertEquals(1.5f + (1f - 1f / 50f), BiasList.scoreFor(50), 1e-4f)
    }

    @Test
    fun `score is strictly monotonic with diminishing returns`() {
        var last = BiasList.scoreFor(2)
        for (freq in 3..40) {
            val s = BiasList.scoreFor(freq)
            assertTrue("freq $freq", s > last)
            last = s
        }
        assertTrue(last < BiasList.SCORE_BASE + 1f) // never reaches the 2.5 asymptote
    }

    // ---- updates ----

    @Test
    fun `a re-encountered word updates frequency, score and lastUsed`() {
        val list = BiasList.empty
            .withEncountered("kubernetes", frequency = 2, lastUsed = 10L)
            .withEncountered("kubernetes", frequency = 5, lastUsed = 20L)

        val e = list.entries.single()
        assertEquals(5, e.frequencyAtJoin)
        assertEquals(20, e.lastUsed)
        assertEquals(BiasList.scoreFor(5), e.score, 1e-6f) // tracks current frequency
    }

    @Test
    fun `a word meeting the floor for the first time joins with its current frequency`() {
        val list = BiasList.empty.withEncountered("kubernetes", frequency = 1, lastUsed = 1L)
        assertTrue(list.entries.isEmpty())

        val list2 = list.withEncountered("kubernetes", frequency = 4, lastUsed = 9L)
        val e = list2.entries.single()
        assertEquals(4, e.frequencyAtJoin)
        assertEquals(BiasList.scoreFor(4), e.score, 1e-6f)
    }

    // ---- selection ----

    @Test
    fun `selection takes the most recently used entries up to the cap`() {
        val cap = 3
        var list = BiasList.empty
        for (i in 1..5) {
            list = list.withEncountered(word = "w$i", frequency = 2, lastUsed = i.toLong())
        }
        val picked = list.select(cap)
        // w1..w5 with lastUsed 1..5; the cap keeps the newest three, newest first.
        assertEquals(listOf("w5", "w4", "w3"), picked.map { it.word })
    }

    @Test
    fun `selection with no cap set takes the default cap`() {
        var list = BiasList.empty
        for (i in 1..(BiasList.DEFAULT_CAP + 5)) {
            list = list.withEncountered(word = "w$i", frequency = 2, lastUsed = i.toLong())
        }
        assertEquals(BiasList.DEFAULT_CAP, list.select(null).size)
    }

    @Test
    fun `a cap smaller than the floor still selects nothing illegal`() {
        var list = BiasList.empty
        for (i in 1..5) {
            list = list.withEncountered(word = "w$i", frequency = 2, lastUsed = i.toLong())
        }
        assertEquals(0, list.select(0).size)
    }

    // ---- encoding ----

    @Test
    fun `encode renders sherpa lines with a score after each word`() {
        val lines = BiasList.encode(
            listOf(
                entry("kubernetes", freq = 2, lastUsed = 1L),
                entry("canmore", freq = 4, lastUsed = 2L),
            ),
        )
        val expected = listOf(
            "kubernetes :2.0",
            "canmore :" + (1.5f + (1f - 1f / 4f)), // freq 4 -> 2.25
        )
        assertEquals(expected.joinToString("\n"), lines)
    }

    @Test
    fun `encode of an empty selection is empty`() {
        assertEquals("", BiasList.encode(emptyList()))
    }

    // ---- persistence round trip ----

    @Test
    fun `serde round trip preserves entries`() {
        val list = BiasList.empty
            .withEncountered("kubernetes", frequency = 2, lastUsed = 100L)
            .withEncountered("canmore", frequency = 9, lastUsed = 200L)
        val restored = BiasList.fromJson(list.toJson())
        assertEquals(list.entries, restored.entries)
    }

    @Test
    fun `serde of corrupt json yields empty`() {
        assertEquals(BiasList.empty, BiasList.fromJson("{not json"))
    }

    @Test
    fun `admission gate blocks single letters and odd characters from the rebuild`() {
        // syncFromTypingHistory's rebuild runs history words through admits()
        // before writing — the same gate as withEncountered. These must ALL
        // be refused (single letters snuck in when the rebuild bypassed it).
        for (word in listOf("a", "I", "x", "1", "-", "'")) {
            assertFalse("should refuse: $word", BiasList.admits(word = word, frequency = 99))
        }
        // Multi-char with apostrophe/hyphen still admitted (O'Brien, co-op).
        assertTrue(BiasList.admits(word = "O'Brien", frequency = 3))
        assertTrue(BiasList.admits(word = "co-op", frequency = 3))
    }

    @Test
    fun `rebuilding from an eligible set replaces entries instead of appending`() {
        // syncFromTypingHistory is a reconcile: the stored list is rewritten
        // to exactly the eligible set, so entries that fell out of it (old
        // dictionary-word artifacts, locale dupes) are gone after refresh.
        val stale = BiasList.empty
            .withEncountered("thestaleone", frequency = 3, lastUsed = 100L)
            .withEncountered("kubernetes", frequency = 2, lastUsed = 90L)
        assertEquals(2, stale.entries.size)

        val rebuilt = BiasList(
            listOf(BiasList.Entry("kubernetes", frequencyAtJoin = 5, score = BiasList.scoreFor(5), lastUsed = 200L)),
        )
        assertEquals(listOf("kubernetes"), rebuilt.entries.map { it.word })
    }
}
