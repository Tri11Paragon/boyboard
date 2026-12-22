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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Unit tests for the typing-history skip log.
 *
 * The log is a process-wide singleton, so every test starts by initializing
 * it with a fresh temporary directory (initializing with a different
 * directory reloads state, which resets the object).
 */
class TypingHistorySkipLogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun freshDir(): File = tempFolder.newFolder()

    @Test
    fun `records a word and merges duplicates`() {
        TypingHistorySkipLog.init(freshDir())

        TypingHistorySkipLog.recordSkipped("recieve", "receive", 1, 100)
        TypingHistorySkipLog.recordSkipped("recieve", "receive", 1, 200)

        val all = TypingHistorySkipLog.getAll()
        assertEquals(1, all.size)
        val entry = all[0]
        assertEquals("recieve", entry.word)
        assertEquals("receive", entry.closestMatch)
        assertEquals(1, entry.distance)
        assertEquals(2, entry.count)
        assertEquals(100L, entry.firstTs)
        assertEquals(200L, entry.lastTs)
    }

    @Test
    fun `merge keeps firstTs, monotonic lastTs, and latest match info`() {
        TypingHistorySkipLog.init(freshDir())

        TypingHistorySkipLog.recordSkipped("teh", "out-of-order-match", 1, 200)
        TypingHistorySkipLog.recordSkipped("teh", "the", 1, 100) // older ts

        val entry = TypingHistorySkipLog.getAll()[0]
        assertEquals(2, entry.count)
        assertEquals(200L, entry.firstTs)
        assertEquals(200L, entry.lastTs) // monotonic: older ts does not lower it
        assertEquals("the", entry.closestMatch) // latest match info wins
    }

    @Test
    fun `getAll is sorted by most recently seen first`() {
        TypingHistorySkipLog.init(freshDir())

        TypingHistorySkipLog.recordSkipped("old", "a", 1, 100)
        TypingHistorySkipLog.recordSkipped("new", "b", 1, 300)
        TypingHistorySkipLog.recordSkipped("mid", "c", 1, 200)

        val words = TypingHistorySkipLog.getAll().map { it.word }
        assertEquals(listOf("new", "mid", "old"), words)
    }

    @Test
    fun `log is capped at MAX_ENTRIES keeping most recent`() {
        TypingHistorySkipLog.init(freshDir())

        for (i in 0 until TypingHistorySkipLog.MAX_ENTRIES + 50) {
            TypingHistorySkipLog.recordSkipped("word$i", "match$i", 1, i.toLong())
        }

        val all = TypingHistorySkipLog.getAll()
        assertEquals(TypingHistorySkipLog.MAX_ENTRIES, all.size)
        assertEquals("word${TypingHistorySkipLog.MAX_ENTRIES + 49}", all[0].word)
        assertFalse(TypingHistorySkipLog.contains("word0"))
        assertFalse(TypingHistorySkipLog.contains("word49"))
        assertTrue(TypingHistorySkipLog.contains("word50"))
        assertTrue(TypingHistorySkipLog.contains("word${TypingHistorySkipLog.MAX_ENTRIES + 49}"))
    }

    @Test
    fun `records persist across reload`() {
        val dir = freshDir()
        TypingHistorySkipLog.init(dir)

        TypingHistorySkipLog.recordSkipped("recieve", "receive", 1, 100)
        TypingHistorySkipLog.recordSkipped("teh", "the", 1, 200)

        TypingHistorySkipLog.reload() // flushes pending write, then reloads

        val file = File(dir, TypingHistorySkipLog.FILE_NAME)
        assertTrue("skip log file must exist", file.exists())

        val all = TypingHistorySkipLog.getAll()
        assertEquals(2, all.size)
        assertEquals("teh", all[0].word) // most recent first
        assertEquals("recieve", all[1].word)
        assertEquals(200L, all[0].lastTs)
    }

    @Test
    fun `stale case-variant flags are dropped on load`() {
        val dir = freshDir()
        TypingHistorySkipLog.init(dir)

        // Simulate what the buggy first release wrote: "Received" was flagged
        // as a case variant of "received" (a false positive), alongside a
        // genuine misspelling flag.
        TypingHistorySkipLog.recordSkipped("Received", "received", 1, 100)
        TypingHistorySkipLog.recordSkipped("recieve", "receive", 1, 200)

        // reload flushes the pending write, then loads through the migration,
        // which must drop the case-variant false positive but keep the rest.
        TypingHistorySkipLog.reload()

        val words = TypingHistorySkipLog.getAll().map { it.word }
        assertEquals(listOf("recieve"), words)
        assertFalse(TypingHistorySkipLog.contains("Received"))
        assertTrue(TypingHistorySkipLog.contains("recieve"))

        // The cleanup is persisted: the rewritten file no longer carries it.
        TypingHistorySkipLog.reload()
        assertEquals(listOf("recieve"), TypingHistorySkipLog.getAll().map { it.word })
    }

    @Test
    fun `corrupt file is backed up and log starts empty`() {
        val dir = freshDir()
        File(dir, TypingHistorySkipLog.FILE_NAME).writeText("{ this is not json ]")

        TypingHistorySkipLog.init(dir)

        assertTrue(TypingHistorySkipLog.getAll().isEmpty())
        val backups = dir.listFiles { f -> f.name.startsWith("${TypingHistorySkipLog.FILE_NAME}.corrupt-") }
        assertEquals(1, backups?.size)
        assertFalse(File(dir, TypingHistorySkipLog.FILE_NAME).exists())

        // Recording still works afterwards and creates a fresh file.
        TypingHistorySkipLog.recordSkipped("recieve", "receive", 1, 100)
        assertEquals(1, TypingHistorySkipLog.getAll().size)
        TypingHistorySkipLog.reload()
        assertEquals(1, TypingHistorySkipLog.getAll().size)
    }

    @Test
    fun `remove and clear are persisted`() {
        val dir = freshDir()
        TypingHistorySkipLog.init(dir)

        TypingHistorySkipLog.recordSkipped("one", "a", 1, 100)
        TypingHistorySkipLog.recordSkipped("two", "b", 1, 200)

        TypingHistorySkipLog.remove("one")
        TypingHistorySkipLog.reload()
        assertEquals(listOf("two"), TypingHistorySkipLog.getAll().map { it.word })

        TypingHistorySkipLog.clear()
        TypingHistorySkipLog.reload()
        assertTrue(TypingHistorySkipLog.getAll().isEmpty())
    }

    @Test
    fun `initializing with a different directory resets state`() {
        val dirA = freshDir()
        val dirB = freshDir()
        TypingHistorySkipLog.init(dirA)

        TypingHistorySkipLog.recordSkipped("recieve", "receive", 1, 100)
        assertEquals(1, TypingHistorySkipLog.getAll().size)
        TypingHistorySkipLog.reload() // flush the async persist before switching dirs

        TypingHistorySkipLog.init(dirB) // different directory -> reload from disk
        assertTrue(TypingHistorySkipLog.getAll().isEmpty())

        // And dirA's data is untouched on disk.
        TypingHistorySkipLog.init(dirA)
        assertEquals(1, TypingHistorySkipLog.getAll().size)
    }

    @Test
    fun `blank words are ignored`() {
        TypingHistorySkipLog.init(freshDir())

        TypingHistorySkipLog.recordSkipped("", "receive", 1, 100)
        TypingHistorySkipLog.recordSkipped("   ", "receive", 1, 100)

        assertTrue(TypingHistorySkipLog.getAll().isEmpty())
    }
}