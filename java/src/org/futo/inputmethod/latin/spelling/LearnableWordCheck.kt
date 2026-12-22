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

/**
 * What counts as a learnable "word" for the user-history dictionary.
 *
 * Upstream feeds every token it extracts to the learner without checking
 * that the token is a word at all — a blank/whitespace token (observed on
 * device as a learned " " with a 300+ count, likely a buffer-derived
 * string from an edit-handling path) or a punctuation run gets counted
 * like vocabulary. The learned dictionary is a WORD dictionary; enforce
 * that at its single writer.
 */
object LearnableWordCheck {
    /**
     * True when [word] contains at least one letter or digit, i.e. it is
     * shaped like a word. Rejects blank and whitespace-only strings
     * (including NBSP and other non-[Character.isWhitespace] spaces),
     * punctuation runs, and emoji-only tokens; accepts anything with at
     * least one letter or digit, including hyphenated and apostrophized
     * words, "2nd"-style tokens, and accented letters.
     *
     * Code-point based so astral-plane letters count (Java callers:
     * `LearnableWordCheck.isLearnableWord(word)` via @JvmStatic).
     */
    @JvmStatic
    fun isLearnableWord(word: String): Boolean =
        word.codePoints().anyMatch { codePoint -> Character.isLetterOrDigit(codePoint) }
}
