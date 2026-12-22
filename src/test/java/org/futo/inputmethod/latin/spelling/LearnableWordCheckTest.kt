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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the learnable-word shape check at the user-history
 * dictionary's single writer. A blank token was observed on device as a
 * learned entry with a 300+ count (" " listed as typed 302×) — upstream
 * feeds buffer-derived tokens to the learner without checking they are
 * words at all.
 */
class LearnableWordCheckTest {

    @Test
    fun `blank and whitespace tokens are rejected`() {
        assertFalse(LearnableWordCheck.isLearnableWord(""))
        assertFalse(LearnableWordCheck.isLearnableWord(" "))
        assertFalse(LearnableWordCheck.isLearnableWord("  "))
        // NBSP, EN QUAD and ZERO WIDTH SPACE are spaces that
        // Character.isWhitespace does not all report — the code-point
        // letter-or-digit rule rejects them regardless.
        assertFalse(LearnableWordCheck.isLearnableWord("\u00A0"))
        assertFalse(LearnableWordCheck.isLearnableWord("\u2005"))
        assertFalse(LearnableWordCheck.isLearnableWord("\u200B"))
    }

    @Test
    fun `punctuation runs and emoji-only tokens are rejected`() {
        assertFalse(LearnableWordCheck.isLearnableWord("!!!"))
        assertFalse(LearnableWordCheck.isLearnableWord("..."))
        assertFalse(LearnableWordCheck.isLearnableWord("--"))
        assertFalse(LearnableWordCheck.isLearnableWord("\uD83D\uDE00")) // 😀
    }

    @Test
    fun `ordinary and decorated words are accepted`() {
        assertTrue(LearnableWordCheck.isLearnableWord("zbrnq"))
        assertTrue(LearnableWordCheck.isLearnableWord("don't"))
        assertTrue(LearnableWordCheck.isLearnableWord("e-mail"))
        assertTrue(LearnableWordCheck.isLearnableWord("2nd"))
        assertTrue(LearnableWordCheck.isLearnableWord("café"))
        assertTrue(LearnableWordCheck.isLearnableWord("Received"))
    }
}
