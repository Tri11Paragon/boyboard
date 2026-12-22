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

import org.futo.inputmethod.latin.Dictionary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the typing-history misspelling gate core.
 *
 * The lookups below mock a main dictionary: only the words listed have a
 * frequency; everything else is [Dictionary.NOT_A_PROBABILITY].
 */
class SpellingSimilarityGuardTest {

    private fun lookupWith(vararg frequencies: Pair<String, Int>): SpellingSimilarityGuard.WordFrequencyLookup {
        val map = frequencies.toMap()
        return SpellingSimilarityGuard.WordFrequencyLookup { word ->
            map[word] ?: Dictionary.NOT_A_PROBABILITY
        }
    }

    // --- The motivating cases -------------------------------------------------

    @Test
    fun `recieve is blocked by receive`() {
        val match = SpellingSimilarityGuard.findCloseMatch(
            "recieve",
            lookupWith("receive" to 50_000),
        )
        assertNotNull("recieve must be detected as a misspelling of receive", match)
        assertEquals("receive", match!!.word)
        assertEquals(1, match.distance)
    }

    @Test
    fun `teh is blocked by the via transposition`() {
        val match = SpellingSimilarityGuard.findCloseMatch(
            "teh",
            lookupWith("the" to 1_000_000),
        )
        assertNotNull(match)
        assertEquals("the", match!!.word)
    }

    @Test
    fun `qwen is not blocked because its close words are rare`() {
        // "qwen" is one edit from "wen" and "gwen", but both are rare, so
        // nothing common is close enough to block a genuine new word.
        val match = SpellingSimilarityGuard.findCloseMatch(
            "qwen",
            lookupWith("wen" to 12, "gwen" to 80),
        )
        assertNull("qwen must still be learnable", match)
    }

    @Test
    fun `boyboard is not blocked`() {
        // Nearest common word "board" is far more than one edit away.
        val match = SpellingSimilarityGuard.findCloseMatch(
            "boyboard",
            lookupWith("board" to 90_000, "boy" to 80_000),
        )
        assertNull(match)
    }

    // --- Threshold behaviour ---------------------------------------------------

    @Test
    fun `matched word exactly at threshold is blocked`() {
        val match = SpellingSimilarityGuard.findCloseMatch(
            "recieve",
            lookupWith("receive" to SpellingSimilarityGuard.MIN_COMMON_FREQUENCY),
        )
        assertNotNull(match)
    }

    @Test
    fun `matched word just below threshold is not blocked`() {
        val match = SpellingSimilarityGuard.findCloseMatch(
            "recieve",
            lookupWith("receive" to SpellingSimilarityGuard.MIN_COMMON_FREQUENCY - 1),
        )
        assertNull(match)
    }

    @Test
    fun `most frequent close match wins`() {
        // "tsu" (substitute last t->u) and "tat" (substitute middle s->a) are
        // both one edit from "tst"; the more frequent one must win.
        val match = SpellingSimilarityGuard.findCloseMatch(
            "tst",
            lookupWith("tsu" to 900, "tat" to 200),
        )
        assertNotNull(match)
        assertEquals("tsu", match!!.word)
    }

    @Test
    fun `custom minimum frequency is honoured`() {
        val match = SpellingSimilarityGuard.findCloseMatch(
            "recieve",
            lookupWith("receive" to 500),
            minFrequency = 1_000,
        )
        assertNull(match)
    }

    // --- Case handling ----------------------------------------------------------

    @Test
    fun `auto-capitalized teh is blocked via lower-cased form`() {
        val match = SpellingSimilarityGuard.findCloseMatch(
            "Teh",
            lookupWith("the" to 1_000_000),
        )
        assertNotNull("Teh must be caught by checking the lower-cased form", match)
        assertEquals("the", match!!.word)
    }

    @Test
    fun `capitalized correct word is not blocked`() {
        // The reported bug: "Received" (auto-capitalized at a sentence start)
        // was flagged as a misspelling of "received" because the neighbor
        // "received" (R -> r) matched case-sensitively as a different word.
        // A word that differs from a dictionary word only by capitalization is
        // correctly spelled and must never be flagged.
        val match = SpellingSimilarityGuard.findCloseMatch(
            "Received",
            lookupWith("received" to 50_000),
        )
        assertNull("Received must not be flagged as a misspelling of received", match)
    }

    @Test
    fun `capitalized misspelling is still blocked`() {
        // The capitalization fix must not excuse genuine misspellings that
        // happen to start with a capital: "Recieve" is still one transposition
        // from "receive" (found via its lower-cased form).
        val match = SpellingSimilarityGuard.findCloseMatch(
            "Recieve",
            lookupWith("receive" to 50_000),
        )
        assertNotNull("Recieve must still be caught", match)
        assertEquals("receive", match!!.word)
    }

    @Test
    fun `case variant known to dict is not confused with a rare lookalike`() {
        // "Received" is a case variant of the common "received". Even though
        // an unrelated common word could sit nearby in the dictionary, the
        // known capitalized form wins and the word is not flagged.
        val match = SpellingSimilarityGuard.findCloseMatch(
            "Received",
            lookupWith("received" to 50_000, "receivd" to 900),
        )
        assertNull(match)
    }

    // --- Edge cases --------------------------------------------------------------

    @Test
    fun `words with whitespace are ignored`() {
        assertNull(SpellingSimilarityGuard.findCloseMatch("rec eive", lookupWith("receive" to 50_000)))
        assertNull(SpellingSimilarityGuard.findCloseMatch("", lookupWith("receive" to 50_000)))
        assertNull(SpellingSimilarityGuard.findCloseMatch("   ", lookupWith("receive" to 50_000)))
    }

    @Test
    fun `neighbor generation for a two-letter word`() {
        val neighbors = SpellingSimilarityGuard.editDistanceOneNeighbors("ab").toSet()
        // Deletions: "b", "a". Transposition: "ba". Substitutions: 25 + 25.
        assertEquals(2 + 1 + 25 + 25, neighbors.size)
        assertTrue(neighbors.contains("ba"))
        assertTrue(neighbors.contains("bb"))
        assertTrue(neighbors.contains("az"))
        assertTrue(!neighbors.contains("ab")) // original is not a neighbor
    }

    @Test
    fun `deletion neighbors of comitted include omitted`() {
        val neighbors = SpellingSimilarityGuard.editDistanceOneNeighbors("comitted").toSet()
        assertTrue(neighbors.contains("omitted"))
    }

    @Test
    fun `neighbor generation never splits surrogate pairs`() {
        val word = "a\u00e9\uD83D\uDE00b" // a + e-acute + grinning face + b
        val neighbors = SpellingSimilarityGuard.editDistanceOneNeighbors(word)
        for (neighbor in neighbors) {
            var loneSurrogate = false
            for (index in neighbor.indices) {
                val char = neighbor[index]
                if (Character.isHighSurrogate(char)) {
                    if (index + 1 >= neighbor.length || !Character.isLowSurrogate(neighbor[index + 1])) {
                        loneSurrogate = true
                    }
                } else if (Character.isLowSurrogate(char)) {
                    if (index == 0 || !Character.isHighSurrogate(neighbor[index - 1])) {
                        loneSurrogate = true
                    }
                }
            }
            assertTrue("lone surrogate in: $neighbor", !loneSurrogate)
        }
        // Deleting the emoji code point yields "a\u00e9b" as a single code point sequence.
        assertTrue(neighbors.contains("a\u00e9b"))
    }

    @Test
    fun `single character word only produces substitutions`() {
        val neighbors = SpellingSimilarityGuard.editDistanceOneNeighbors("q").toSet()
        assertEquals(25, neighbors.size) // a-z minus "q"
    }
}