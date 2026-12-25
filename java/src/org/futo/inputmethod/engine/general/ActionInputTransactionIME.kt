package org.futo.inputmethod.engine.general

import android.view.inputmethod.EditorInfo
import org.futo.inputmethod.engine.IMEHelper
import org.futo.inputmethod.engine.IMEInterface
import org.futo.inputmethod.event.Event
import org.futo.inputmethod.latin.InputConnectionInternalComposingWrapper
import org.futo.inputmethod.latin.SupportsNonComposing
import org.futo.inputmethod.latin.VoiceInputAlternativeIC
import org.futo.inputmethod.latin.VoiceInputAlternativeICComposing
import org.futo.inputmethod.latin.common.Constants
import org.futo.inputmethod.latin.common.InputPointers
import org.futo.inputmethod.latin.uix.ActionInputTransaction
import org.futo.inputmethod.latin.uix.getSetting
import org.futo.inputmethod.latin.uix.utils.TextContext
import org.futo.inputmethod.v2keyboard.KeyboardLayoutSetV2

class ActionInputTransactionIME(val helper: IMEHelper) : IMEInterface, ActionInputTransaction {
    val useComposingMode = run {
        val inputType = helper.getCurrentEditorInfo()?.inputType ?: 0
        val inputClass = inputType and EditorInfo.TYPE_MASK_CLASS
        inputClass == EditorInfo.TYPE_CLASS_TEXT
    }

    val ic = if(helper.context.getSetting(VoiceInputAlternativeIC) && SupportsNonComposing && useComposingMode) {
        InputConnectionInternalComposingWrapper(
            helper.context.getSetting(VoiceInputAlternativeICComposing),
            true,
            helper.getCurrentInputConnection())
    } else {
        helper.getCurrentInputConnection()
    }

    override fun onCreate() {}
    override fun onDestroy() {}
    override fun onDeviceUnlocked() {}
    override fun onStartInput() {}
    override fun onOrientationChanged() {}
    override fun onFinishInput() {}
    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        composingSpanStart: Int,
        composingSpanEnd: Int
    ) {
        if(ic is InputConnectionInternalComposingWrapper) {
            if(!ic.mightBeBelated(oldSelStart, oldSelEnd, newSelStart, newSelEnd)) {
                ic.cursorUpdated(oldSelStart, oldSelEnd, newSelStart, newSelEnd)
            }
        }
    }

    override fun isGestureHandlingAvailable(): Boolean = false
    override fun onEvent(event: Event) {}
    override fun onStartBatchInput() {}
    override fun onUpdateBatchInput(batchPointers: InputPointers?) {}
    override fun onEndBatchInput(batchPointers: InputPointers?) {}
    override fun onCancelBatchInput() {}
    override fun onCancelInput() {}
    override fun onFinishSlidingInput() {}
    override fun onCustomRequest(requestCode: Int): Boolean = false
    override fun onMovePointer(steps: Int, stepOverWords: Boolean, select: Boolean?) {}
    override fun onMoveDeletePointer(steps: Int) {}
    override fun onUpWithDeletePointerActive() {}
    override fun onUpWithPointerActive() {}
    override fun onSwipeLanguage(direction: Int) {}
    override fun onMovingCursorLockEvent(canMoveCursor: Boolean) {}
    override fun clearUserHistoryDictionaries() {}
    override fun requestSuggestionRefresh() {}
    override fun onLayoutUpdated(layout: KeyboardLayoutSetV2) { }

    override val textContext: TextContext = TextContext(
        beforeCursor = ic?.getTextBeforeCursor(Constants.VOICE_INPUT_CONTEXT_SIZE, 0),
        afterCursor = ic?.getTextAfterCursor(Constants.VOICE_INPUT_CONTEXT_SIZE, 0)
    )

    private var isFinished = false
    private var partialText = ""

    // Boyboard: some apps (Discord's send flow observed 2026-12-24) rebuild their
    // editor mid-transaction without finishing input: the InputConnection object
    // stays the same and writes still return true, but composing regions stop
    // rendering and reads (getTextBeforeCursor) return null — the partials go
    // into a detached buffer while the visible box sits empty. Detect that and
    // fall back to committing the new words per partial (the keystroke path,
    // which the app demonstrably still renders). Partials are cumulative, so
    // after the switch only the delta since the last committed partial is sent.
    private var composingBroken = false

    /**
     * Delta-mode state, text-keyed (indices shift when the engine re-renders
     * a decode without its polish — commas dropped etc. — so positions are
     * never stored):
     *  - [deliveredPrefix]: cumulative engine text whose words are OUT of any
     *    live box (each rebuild = a send; the box content left with it).
     *  - [boxCommitted]: what we have put into the CURRENT live box.
     *  The current box's words = the cumulative partial minus
     *  [deliveredPrefix], located by longest-common-prefix then advanced to
     *  the next sentence boundary (corrections of in-box words stay
     *  possible; delivered sentences are never re-typed).
     */
    private var deliveredPrefix = ""
    private var boxCommitted = ""
    private var everReadable = false

    /**
     * Delta mode revisions policy (user decision 2026-12-24): once the editor
     * detached and we switched to committing deltas, the words are DELIVERED
     * as spoken — the engine may not rewrite them afterward. Concretely:
     *  - partials that only EXTEND the delivered text commit their new suffix
     *    (into whatever the live editor is now — after a send that is the
     *    fresh, empty box, so post-send words land alone, not re-dumped);
     *  - partials/Finals that REVISE already-delivered text (mid-stream
     *    corrections, punctuation polish) are DROPPED, with the baseline
     *    silently advanced so later genuinely-new words still flow;
     *  - no deleteSurroundingText ever: we never own text outside what the
     *    engine appended, and after a send our old tail is not in the box.
     */
    private var lastLiveIc: Int? = null

    /**
     * Delta mode must NOT use the [ic] captured at transaction start: an app
     * that rebuilds its editor mid-transaction (Discord's send flow) keeps the
     * old object alive but orphaned — writes into it return true and land in
     * nothing (observed: commitText into it was invisible). Re-resolve the
     * live connection per write, exactly like the typing path
     * (RichInputConnection.updateConnection does before every operation).
     */
    /** Punctuation-only residue: sentence-end polish with no new words. */
    private fun isPunctuationOrSpace(c: Char): Boolean =
        c == '.' || c == ',' || c == '!' || c == '?' || c == ';' || c == ':' ||
            c == ' ' || c == '\n' || c == '\t' || c == '"' || c == '\'' || c == '’' || c == '-'

    /**
     * Start of the not-yet-delivered tail: after the last sentence-terminal
     * punctuation followed by a space/end (a complete sentence), at or after
     * [from]. Anything before it is treated as delivered when the editor
     * rebuilds — the send completed that sentence.
     */
    private fun sentenceBoundary(text: String, from: Int): Int {
        var boundary = from
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?') {
                var j = i + 1
                while (j < text.length && (text[j] == '"' || text[j] == '\'' || text[j] == '’')) j++
                if (j >= text.length) {
                    boundary = j
                    i = j
                } else if (text[j] == ' ' || text[j] == '\n') {
                    boundary = j + 1
                    i = j + 1
                } else {
                    // Not a sentence end (e.g. "3.5" or an abbreviation):
                    // keep scanning from the character after the punctuation.
                    i = j
                }
            } else {
                i++
            }
        }
        return boundary
    }

    /**
     * Resolve the live connection. Called at the TOP of updatePartial — the
     * rebuild (another send) must be detected before any head/delta math,
     * not lazily inside a commit (a stale segment head computed before the
     * reset used to land in the fresh box, preceded by punctuation).
     */
    private fun syncLiveConnection() {
        val live = helper.getCurrentInputConnection()
        val liveHash = live?.hashCode()
        if (liveHash != lastLiveIc) {
            if (lastLiveIc != null) {
                // The app rebuilt its editor: the old box content was SENT.
                deliveredPrefix += boxCommitted
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.w("VoiceInputTxn", "live ic changed $lastLiveIc -> $liveHash; box delivered (${boxCommitted.length} chars), delivered prefix now ${deliveredPrefix.length}")
                }
            }
            boxCommitted = ""
            lastLiveIc = liveHash
        }
    }

    private fun commitDelta(delta: String) {
        if (delta.isEmpty()) return
        val ok = (helper.getCurrentInputConnection() ?: ic)?.commitText(delta, 1)
        if (ok != true) {
            android.util.Log.w("VoiceInputTxn", "commitDelta failed (len=${delta.length}, ic=${lastLiveIc})")
        }
    }
    override fun updatePartial(text: String) {
        if (isFinished || !useComposingMode) return
        helper.requestCursorUpdate()
        partialText = text
        if (composingBroken) syncLiveConnection()
        if (!composingBroken) {
            val ok = ic?.setComposingText(
                partialText,
                1
            )
            // Composing-region health probe: an editor that serves reads returns
            // "" or text; null (or a failed write) on the same connection means
            // the app detached the buffer under us. One cheap read per partial.
            val readable = try { ic?.getTextBeforeCursor(1, 0) } catch (e: Exception) { null }
            if (readable != null) everReadable = true
            if (readable == null || ok != true) {
                composingBroken = true
                // Prior words count as delivered only if some earlier partial
                // landed in a live editor (they rode along with a send, as with
                // Discord). If reads never worked, nothing was ever shown: commit
                // the full text. The segment variables start in sync with that
                // baseline — segmentStart=0 would make the first segment cover
                // the whole pre-send text and re-type it into the fresh box.
                // Prior words count as delivered only if some earlier partial
                // landed in a live editor (they rode along with a send, as with
                // Discord). If reads never worked, nothing was ever shown: the
                // full text is still to be typed.
                deliveredPrefix = if (everReadable) partialText else ""
                boxCommitted = ""
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.w("VoiceInputTxn", "composing broken (read=${if (readable == null) "null" else "ok"} write=$ok); switching to commit-delta, delivered prefix ${deliveredPrefix.length}")
                }
            }
        } else {
            // Delta mode, text-keyed. The current box's words are the tail of
            // the cumulative partial after [deliveredPrefix]. The engine
            // re-renders the box's words freely (drops commas between
            // partials), so locate the tail by longest-common-prefix and then
            // round UP to the next complete sentence — a sentence already
            // counted as delivered is never sliced mid-word, and polish that
            // lands after a rebuild stays in the delivered region instead of
            // re-typing into the fresh box.
            var start = if (partialText.startsWith(deliveredPrefix)) {
                deliveredPrefix.length
            } else {
                val lcp = partialText.commonPrefixWith(deliveredPrefix).length
                sentenceBoundary(partialText, lcp)
            }

            // The box starts with real words; delivered-sentence polish residue
            // (a period arriving after a send) is not re-typed. The skip is
            // made PERMANENT by folding it into deliveredPrefix — computing it
            // only when the box is empty made the next partial's inBox diverge
            // by one space and churn the correction path (the " space" Brett
            // saw re-inserted in front).
            if (boxCommitted.isEmpty()) {
                val segment = partialText.substring(start)
                val firstWord = segment.indexOfFirst { !isPunctuationOrSpace(it) }
                if (firstWord < 0) return
                start += firstWord
                if (start > deliveredPrefix.length) {
                    deliveredPrefix = partialText.substring(0, start)
                }
            }
            val inBox = partialText.substring(start)

            if (inBox.startsWith(boxCommitted)) {
                // Extension: append the new words.
                val tail = inBox.substring(boxCommitted.length)
                if (tail.isNotEmpty()) {
                    commitDelta(tail)
                    boxCommitted = inBox
                }
            } else {
                // The engine rewrote in-box words ("prove" -> "process"):
                // correct them in place. Verify the box actually holds the
                // text we are about to delete — the app may have cleared or
                // rebuilt it without changing the connection (the wipe Brett
                // saw: delete ran against a box that no longer held our tail).
                // On mismatch: nothing of ours is reliably in the box — commit
                // the whole in-box tail fresh and never delete blindly.
                val common = inBox.commonPrefixWith(boxCommitted)
                val live = helper.getCurrentInputConnection() ?: ic
                val toDelete = boxCommitted.length - common.length
                val expected = boxCommitted.substring(common.length)
                val before = try { live?.getTextBeforeCursor(toDelete, 0) } catch (e: Exception) { null }
                if (before != null && before.endsWith(expected)) {
                    try {
                        live?.deleteSurroundingText(toDelete, 0)
                    } catch (e: Exception) {
                        if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                            android.util.Log.w("VoiceInputTxn", "deleteSurroundingText failed: ${e.message}")
                        }
                    }
                    commitDelta(inBox.substring(common.length))
                    boxCommitted = inBox
                } else if (before != null) {
                    // Read SUCCEEDED and proved our tail is not in the box:
                    // the box was cleared/rebuilt without a connection change.
                    // Re-commit the in-box text fresh, no delete.
                    commitDelta(inBox)
                    boxCommitted = inBox
                    if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                        android.util.Log.w("VoiceInputTxn", "box tail mismatch (read=${before.take(20)}); re-committed box fresh (${inBox.length} chars, no delete)")
                    }
                } else {
                    // Read returned null: unknown state, never write blind.
                    // Keep boxCommitted so the next verified partial can act.
                    if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                        android.util.Log.w("VoiceInputTxn", "box tail unreadable (read=null); holding back ${inBox.length} chars")
                    }
                }
            }
        }

        (ic as? InputConnectionInternalComposingWrapper)?.send()
    }

    override fun commit(text: String) {
        if (isFinished) return
        helper.requestCursorUpdate()
        isFinished = true
        if (composingBroken) {
            // Stop-time Final, text-keyed: locate the Final's in-box portion
            // the same way partials are (delivered prefix LCP, rounded up to
            // the next sentence boundary), then append/correct within the box
            // only. Delivered sentences are never re-typed.
            var start = if (text.startsWith(deliveredPrefix)) {
                deliveredPrefix.length
            } else {
                sentenceBoundary(text, text.commonPrefixWith(deliveredPrefix).length)
            }
            var inBox = text.substring(start)
            if (boxCommitted.isEmpty()) {
                val firstWord = inBox.indexOfFirst { !isPunctuationOrSpace(it) }
                if (firstWord < 0) {
                    helper.endInputTransaction(this)
                    (ic as? InputConnectionInternalComposingWrapper)?.send()
                    return
                }
                start += firstWord
                inBox = inBox.substring(firstWord)
            }
            val common = inBox.commonPrefixWith(boxCommitted)
            val toDelete = boxCommitted.length - common.length
            var commitable = inBox.substring(common.length)
            if (toDelete > 0 || commitable.isNotEmpty()) {
                val live = helper.getCurrentInputConnection() ?: ic
                val expected = boxCommitted.substring(common.length)
                val before = try { live?.getTextBeforeCursor(maxOf(toDelete, commitable.length), 0) } catch (e: Exception) { null }
                if (before == null) {
                    // Editor state UNKNOWN (detached buffers serve null reads).
                    // Committing blind re-types text that may already be in the
                    // box; deleting blind eats foreign text. Do nothing.
                    if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                        android.util.Log.w("VoiceInputTxn", "stop: editor state unknown (read=null); skipping final commit (${commitable.length} chars held back)")
                    }
                    helper.endInputTransaction(this)
                    (ic as? InputConnectionInternalComposingWrapper)?.send()
                    return
                }
                if (toDelete > 0 && before.endsWith(expected)) {
                    try {
                        live?.deleteSurroundingText(toDelete, 0)
                    } catch (e: Exception) {
                        if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                            android.util.Log.w("VoiceInputTxn", "deleteSurroundingText failed: ${e.message}")
                        }
                    }
                }
            }
            commitDelta(commitable)
        } else {
            val ok = ic?.commitText(
                text,
                1
            )
            if (ok != true) {
                android.util.Log.w("VoiceInputTxn", "commitText failed (len=${text.length})")
            }
        }
        helper.endInputTransaction(this)
        (ic as? InputConnectionInternalComposingWrapper)?.send()
    }

    override fun cancel() {
        helper.requestCursorUpdate()
        commit(partialText)
        (ic as? InputConnectionInternalComposingWrapper)?.send()
    }

    fun ensureFinished() {
        isFinished = true
    }
}