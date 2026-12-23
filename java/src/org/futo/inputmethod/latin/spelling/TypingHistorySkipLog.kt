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

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Boyboard: persistent record of words the typing-history misspelling gate
 * refused to learn (and, via the one-shot backfill, pre-existing history
 * entries that look like misspellings).
 *
 * Shown read-only on the "Typing history" settings page so the gate is
 * transparent: the user can always see what the keyboard decided not to
 * learn and why ("1 edit from 'receive'").
 *
 * Semantics — this is a *worklist*, not an archive: entries are merged by
 * word (the count goes up every time the gate blocks that word again), the
 * list is capped at [MAX_ENTRIES] most-recently-seen entries, and the
 * settings page's "forget flagged" action removes words from it.
 *
 * Threading: the in-memory map is the source of truth; every mutation is
 * persisted asynchronously (single daemon thread, temp file + rename) so
 * the IME's learning path never does file IO under the gate. The settings
 * page runs in the same process and shares this singleton; [init] is
 * idempotent, and calling it with a different directory reloads from disk
 * (which also makes the object resettable in unit tests).
 *
 * Pure JVM logic: no Android imports, so it is unit-testable off-device.
 */
object TypingHistorySkipLog {

    /** Maximum number of entries kept; oldest (by lastTs) are dropped first. */
    const val MAX_ENTRIES = 200

    /** File name inside the app's filesDir. */
    const val FILE_NAME = "typing_history_skips.json"

    /**
     * One word the gate considers a likely misspelling.
     *
     * @param word the word that was blocked (or, after backfill, a
     *   pre-existing history entry flagged as a misspelling).
     * @param closestMatch the common dictionary word it is one edit from.
     * @param distance edit distance from [word] to [closestMatch].
     * @param count how many times this has been blocked/flagged.
     * @param firstTs seconds-since-epoch of the first block.
     * @param lastTs seconds-since-epoch of the most recent block.
     * @param locale the dictionary locale the gate saw, as [Locale.toString] —
     *   lets keep actions target the same locale instead of guessing. Null
     *   on entries recorded before this field existed (keep falls back to
     *   all-languages for those, the pre-field behavior).
     */
    @Serializable
    data class SkippedWord(
        val word: String,
        val closestMatch: String,
        val distance: Int,
        val count: Int = 1,
        val firstTs: Long,
        val lastTs: Long,
        val locale: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    private var file: File? = null
    private val entries = LinkedHashMap<String, SkippedWord>()
    private var pendingWrite: Future<*>? = null

    private val persistExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "TypingHistorySkipLog-persist").apply { isDaemon = true }
    }

    /**
     * Initializes the log with the app's filesDir. Idempotent: calling it
     * again with the same directory keeps the current in-memory state;
     * calling it with a different directory reloads from that directory's
     * file (this also resets the object for unit tests).
     */
    @JvmStatic
    @Synchronized
    fun init(filesDir: File) {
        val target = File(filesDir, FILE_NAME)
        if (file?.absolutePath == target.absolutePath) return
        file = target
        loadFromFileLocked()
    }

    @JvmStatic
    @Synchronized
    fun isInitialized(): Boolean = file != null

    /**
     * Records that [word] was blocked as a likely misspelling of
     * [closestMatch]. Merges with an existing entry for the same word
     * (count++, latest match info wins, firstTs kept, lastTs monotonic).
     * No-op when the log has not been initialized — the gate blocks the
     * word regardless of whether this can record it.
     */
    @JvmStatic
    @Synchronized
    fun recordSkipped(
        word: String,
        closestMatch: String,
        distance: Int,
        timestampSeconds: Long,
        locale: String? = null,
    ) {
        if (file == null || word.isBlank()) return

        val existing = entries[word]
        val updated = if (existing == null) {
            SkippedWord(word, closestMatch, distance, 1, timestampSeconds, timestampSeconds, locale)
        } else {
            existing.copy(
                closestMatch = closestMatch,
                distance = distance,
                count = existing.count + 1,
                lastTs = maxOf(existing.lastTs, timestampSeconds),
                locale = locale ?: existing.locale,
            )
        }
        entries[word] = updated
        capEntriesLocked()
        persistAsyncLocked()
    }

    /** All entries, most recently seen first. */
    @JvmStatic
    @Synchronized
    fun getAll(): List<SkippedWord> = entries.values.sortedByDescending { it.lastTs }

    @JvmStatic
    @Synchronized
    fun contains(word: String): Boolean = entries.containsKey(word)

    /** Removes an entry (used by the settings page's "forget flagged"). */
    @JvmStatic
    @Synchronized
    fun remove(word: String) {
        if (entries.remove(word) != null) persistAsyncLocked()
    }

    /** Empties the log. */
    @JvmStatic
    @Synchronized
    fun clear() {
        if (entries.isEmpty() && file == null) return
        entries.clear()
        if (file != null) persistAsyncLocked()
    }

    /**
     * Flushes any pending async write, then reloads from the file. Useful
     * after out-of-process modifications and in unit tests to verify the
     * persistence round trip.
     */
    @JvmStatic
    @Synchronized
    fun reload() {
        pendingWrite?.get()
        pendingWrite = null
        loadFromFileLocked()
    }

    // --- internals (all under the object monitor) -------------------------

    private fun capEntriesLocked() {
        val overflow = entries.size - MAX_ENTRIES
        if (overflow <= 0) return
        entries.entries
            .sortedBy { it.value.lastTs }
            .take(overflow)
            .forEach { entries.remove(it.key) }
    }

    private fun loadFromFileLocked() {
        entries.clear()
        val target = file ?: return
        if (!target.exists()) return
        try {
            val parsed = json.decodeFromString<List<SkippedWord>>(target.readText())
            var droppedStaleCaseVariants = false
            for (entry in parsed) {
                // Migration: the gate's first release flagged words that
                // differed from a dictionary word only by capitalization
                // ("Received" reported as one edit from "received") — a bug.
                // The fixed gate never reports a case variant as a match, so
                // any entry whose word equals its closest match ignoring case
                // is a stale false positive. Drop it; rewriting the file makes
                // the cleanup stick.
                if (entry.word.equals(entry.closestMatch, ignoreCase = true)) {
                    droppedStaleCaseVariants = true
                    continue
                }
                entries[entry.word] = entry
            }
            capEntriesLocked()
            if (droppedStaleCaseVariants) persistAsyncLocked()
        } catch (e: Exception) {
            // Corrupt or hand-edited file: keep it around for debugging and
            // start from an empty log.
            try {
                val backup = File(
                    target.parentFile,
                    "$FILE_NAME.corrupt-${System.currentTimeMillis()}"
                )
                target.renameTo(backup)
            } catch (_: Exception) {
                // Best effort; a fresh file will be written on next persist.
            }
        }
    }

    private fun persistAsyncLocked() {
        val target = file ?: return
        val snapshot = entries.values.toList()
        pendingWrite = persistExecutor.submit {
            try {
                val encoded = json.encodeToString(snapshot)
                val temp = File(target.parentFile, "$FILE_NAME.tmp")
                temp.writeText(encoded)
                if (!temp.renameTo(target)) {
                    // renameTo can fail (e.g. across filesystems); fall back
                    // to a direct write. The in-memory state is the source of
                    // truth, so persistence failures are swallowed.
                    target.writeText(encoded)
                    temp.delete()
                }
            } catch (_: Exception) {
                // Best effort.
            }
        }
    }
}