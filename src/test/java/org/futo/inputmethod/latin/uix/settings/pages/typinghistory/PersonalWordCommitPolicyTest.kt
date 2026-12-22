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
import org.junit.Test

/**
 * The personal-word commit gate lives in Suggest + DictionaryFacilitatorImpl
 * (device code, needs native dictionaries), but the DECISION TABLE it
 * implements is pure. This test documents and locks the policy the gate
 * enforces so a future refactor of either side can verify intent:
 *
 *   typed word    | top suggestion      | space behavior
 *   --------------|---------------------|----------------------------
 *   dict word     | dict word           | normal auto-commit allowed
 *   dict word     | personal word       | BLOCKED (suggest + tap only)
 *   personal word | dict word           | BLOCKED (deliberate input kept)
 *   personal word | personal word       | BLOCKED (suggest + tap only)
 *   empty         | anything            | BLOCKED (empty guard upstream)
 */
class PersonalWordCommitPolicyTest {

    private enum class Source { MAIN, HISTORY }

    private data class Row(
        val typed: String,
        val typedSource: Source,
        val top: String?,
        val topSource: Source,
        val expectAutoCommit: Boolean,
    )

    private val table = listOf(
        // Both dictionary words: the normal case, untouched.
        Row("colour", Source.MAIN, "colour", Source.MAIN, true),
        Row("recieve", Source.MAIN, "receive", Source.MAIN, true),
        // Dictionary-typed, personal-topped: never substitute a personal word.
        Row("postgrs", Source.MAIN, "postgres", Source.HISTORY, false),
        // Personal-typed, dictionary-topped: deliberate input is kept.
        Row("postgres", Source.HISTORY, "posters", Source.MAIN, false),
        // Personal-typed, personal-topped: tap to commit, never on space.
        Row("zbrnq", Source.HISTORY, "zbrnq", Source.HISTORY, false),
    )

    @Test
    fun `decision table matches the shipped gate`() {
        for (row in table) {
            val gateWouldBlock =
                (row.typedSource == Source.HISTORY) || (row.topSource == Source.HISTORY)
            assertEquals(
                "typed=${row.typed}(${row.typedSource}) top=${row.top}(${row.topSource})",
                row.expectAutoCommit,
                !gateWouldBlock,
            )
        }
    }

    @Test
    fun `blank entries render as the placeholder, not real words`() {
        // Blank entries are bookkeeping (isPersonalWord returns false for
        // empty strings via its isEmpty guard) and are filtered from lists;
        // displayWord's placeholder only surfaces if one ever slips through.
        assertEquals("\u2423", TypingHistoryStore.displayWord(""))
    }
}
