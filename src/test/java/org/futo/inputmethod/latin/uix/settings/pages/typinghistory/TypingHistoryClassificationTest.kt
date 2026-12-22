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

package org.futo.inputmethod.latin.uix.settings.pages.typinghistory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Unit tests for the typing-history dictionary-word classification and
 * the summary data the screens render.
 *
 * The page hides words the main dictionaries already know (they are the
 * frequency-adaptation data and bury the personal words), so the
 * classification rule has to match the gate's own behavior: a word is a
 * "dictionary word" when the main dictionaries return a probability for
 * it as-is OR for its lowercase form (the dictionaries store lowercase,
 * so "Received" must classify via "received").
 */
class TypingHistoryClassificationTest {

    private fun dictOf(vararg words: String): (String) -> Int {
        val known = words.toSet()
        return { word -> if (word in known) 200 else -1 }
    }

    @Test
    fun `word known as-is is a dictionary word`() {
        assertTrue(isDictionaryKnownWord("receive", dictOf("receive")))
    }

    @Test
    fun `capitalized word found via lowercase variant is a dictionary word`() {
        // Main dictionaries store lowercase; "Received" as typed must not
        // be misclassified as personal.
        assertTrue(isDictionaryKnownWord("Received", dictOf("received")))
        assertTrue(isDictionaryKnownWord("RECEIVED", dictOf("received")))
    }

    @Test
    fun `unknown word is personal`() {
        assertFalse(isDictionaryKnownWord("zbrnq", dictOf("receive", "colour")))
    }

    @Test
    fun `lowercase-only match is not granted to already-lowercase words`() {
        // A word that is itself lowercase and unknown stays personal even
        // though lowercasing it is a no-op (guards the lower != word check).
        assertFalse(isDictionaryKnownWord("qwen", dictOf("received")))
    }

    @Test
    fun `empty dictionary classifies nothing as dictionary word`() {
        assertFalse(isDictionaryKnownWord("the") { -1 })
    }

    @Test
    fun `use count and classification round-trip through the word model`() {
        val word = TypingHistoryWord(
            word = "zbrnq",
            lastUsedSeconds = 1_700_000_000L,
            useCount = 3,
            isDictionaryWord = false,
        )
        assertEquals(3, word.useCount)
        assertFalse(word.isDictionaryWord)

        val dictWord = TypingHistoryWord(
            word = "received",
            lastUsedSeconds = null,
            useCount = null,
            isDictionaryWord = true,
        )
        assertNull(dictWord.useCount)
        assertNull(dictWord.lastUsedSeconds)
        assertTrue(dictWord.isDictionaryWord)
    }

    @Test
    fun `uses sort puts highest count first, missing counts last`() {
        val words = listOf(
            TypingHistoryWord("tiny", 100L, useCount = 1),
            TypingHistoryWord("Alpha", 200L, useCount = 7),
            TypingHistoryWord("omega", 300L, useCount = null),
            TypingHistoryWord("zbrnq", 400L, useCount = 3),
        )
        val sorted = words.sortedByMode(TypingHistorySortMode.USES)
        assertEquals(listOf("Alpha", "zbrnq", "tiny", "omega"), sorted.map { it.word })
    }

    @Test
    fun `uses sort breaks ties alphabetically`() {
        val words = listOf(
            TypingHistoryWord("beta", 100L, useCount = 2),
            TypingHistoryWord("Alpha", 400L, useCount = 2),
            TypingHistoryWord("alpha", 200L, useCount = 2),
        )
        val sorted = words.sortedByMode(TypingHistorySortMode.USES)
        assertEquals(listOf("Alpha", "alpha", "beta"), sorted.map { it.word })
    }

    @Test
    fun `recent sort is most-recent-first and alphabetical sort is case-insensitive`() {
        val words = listOf(
            TypingHistoryWord("zbrnq", 100L, useCount = 9),
            TypingHistoryWord("Alpha", 300L, useCount = 1),
            TypingHistoryWord("beta", 200L, useCount = 5),
        )
        assertEquals(
            listOf("Alpha", "beta", "zbrnq"),
            words.sortedByMode(TypingHistorySortMode.RECENT).map { it.word },
        )
        assertEquals(
            listOf("Alpha", "beta", "zbrnq"),
            words.sortedByMode(TypingHistorySortMode.ALPHABETICAL).map { it.word },
        )
    }

    @Test
    fun `blank tokens get a visible placeholder but keep their stored bytes`() {
        // The placeholder is display-only: forgetting and dialog-prefill both
        // use the raw stored string, so the X must remove exactly what is in
        // the dictionary (a blank entry once survived its X because the
        // native remove matches code points exactly).
        assertEquals("zbrnq", TypingHistoryStore.displayWord("zbrnq"))
        assertEquals("\u2423", TypingHistoryStore.displayWord(" "))
        assertEquals("\u2423", TypingHistoryStore.displayWord("\u00A0"))
        assertEquals("\u2423", TypingHistoryStore.displayWord("  "))
    }

    @Test
    fun `locale summary carries totals for the parent page`() {
        val summary = TypingHistoryLocaleSummary(
            locale = Locale.forLanguageTag("en-CA"),
            totalWords = 1204,
            personalWords = 37,
            classificationAvailable = true,
        )
        assertEquals(1204, summary.totalWords)
        assertEquals(37, summary.personalWords)
        assertEquals("en_CA", summary.locale.toString())
    }
}
