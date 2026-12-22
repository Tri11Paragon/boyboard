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
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/**
 * Unit tests for the typing-history dictionary-name → locale parsing.
 *
 * The learned dictionary is stored at
 * `UserHistoryDictionary.<locale>.dict`, and on current builds the binary
 * dictionary format keeps its data in a DIRECTORY of that name rather than
 * a single file (see `BinaryDictionaryUtils.renameDict`, which handles
 * both forms). Detection must therefore be name-only — this is the bug
 * that made the Typing history page show "No words learned yet" while the
 * keyboard was learning fine.
 */
class TypingHistoryStoreLocaleParsingTest {

    @Test
    fun `directory-form dictionary name parses to locale`() {
        // The exact name observed on device: a directory named like the dict file.
        val locale = TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary.en_CA.dict")
        assertEquals("en_CA", locale.toString())
    }

    @Test
    fun `underscore locale tags round-trip through forLanguageTag`() {
        assertEquals("en_CA", TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary.en_CA.dict").toString())
        assertEquals("en_US", TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary.en_US.dict").toString())
        assertEquals("pt_BR", TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary.pt_BR.dict").toString())
        assertEquals("fr", TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary.fr.dict").toString())
    }

    @Test
    fun `unrelated files and directories are rejected`() {
        assertNull(TypingHistoryStore.dictLocaleFromName("clipboard.json"))
        assertNull(TypingHistoryStore.dictLocaleFromName("typing_history_skips.json"))
        assertNull(TypingHistoryStore.dictLocaleFromName("models"))
        assertNull(TypingHistoryStore.dictLocaleFromName("datastore"))
        assertNull(TypingHistoryStore.dictLocaleFromName("rList"))
    }

    @Test
    fun `migration artifacts are never listed as languages`() {
        // BinaryDictionary writes "<path>.migrate" (temp dict) and "<path>.migrating"
        // (marker directory) during format migration — neither is a learned dictionary.
        assertNull(TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary.en_CA.dict.migrate"))
        assertNull(TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary.en_CA.dict.migrating"))
    }

    @Test
    fun `malformed dictionary names are rejected`() {
        assertNull(TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary..dict"))
        assertNull(TypingHistoryStore.dictLocaleFromName("UserHistoryDictionary."))
        assertNull(TypingHistoryStore.dictLocaleFromName(".dict"))
        assertNull(TypingHistoryStore.dictLocaleFromName(""))
    }
}
