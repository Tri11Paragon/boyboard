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
        if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
            android.util.Log.d("VoiceInputTxn", "onUpdateSelection old=[$oldSelStart,$oldSelEnd] new=[$newSelStart,$newSelEnd] span=[$composingSpanStart,$composingSpanEnd]")
        }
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
     * Delta-mode baseline as a cumulative prefix of the engine's partials:
     * everything before [segmentStart] is DELIVERED (frozen — its words went
     * out with sent messages); everything from [segmentStart] to the end of
     * [segmentCommitted] is what we have put in the CURRENT editor box and
     * may still be corrected (engine re-decodes rewrite its own recent words).
     */
    private var segmentStart = 0
    private var segmentCommitted = ""
    private var lastCommitted = ""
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

    private fun liveConnection(): android.view.inputmethod.InputConnection? {
        val live = helper.getCurrentInputConnection() ?: ic
        val liveHash = live?.hashCode()
        if (liveHash != lastLiveIc) {
            // The app rebuilt its editor again (another send). Everything we
            // had put in the old box left with it — DELIVERED as the message.
            // Split the new segment after the last COMPLETE SENTENCE of the
            // cumulative partial: words after the send but before the engine's
            // next sentence end belong to the message just sent (they were
            // dictated into the old box and left with it), and so does the
            // sentence-end polish that lands in the same partial as the
            // rebuild. Splitting at the partial's end instead made the next
            // head re-type the just-sent sentence (the alternating
            // "refill" Brett saw).
            if (lastLiveIc != null && partialText.length > segmentStart) {
                val boundary = sentenceBoundary(partialText, segmentStart)
                segmentStart = boundary
                segmentCommitted = partialText.substring(boundary)
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.w("VoiceInputTxn", "live ic changed $lastLiveIc -> $liveHash; new segment from $boundary (delivered frozen)")
                }
            }
            lastLiveIc = liveHash
        }
        return live
    }

    private fun commitDelta(delta: String) {
        if (delta.isEmpty()) return
        val ok = liveConnection()?.commitText(delta, 1)
        if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
            android.util.Log.w("VoiceInputTxn", "commitDelta(len=${delta.length}) [${delta.take(30)}] -> $ok ic=${lastLiveIc} was=${ic?.hashCode()}")
        }
    }
    override fun updatePartial(text: String) {
        if (isFinished || !useComposingMode) return
        helper.requestCursorUpdate()
        partialText = text
        if (!composingBroken) {
            val ok = ic?.setComposingText(
                partialText,
                1
            )
            if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                android.util.Log.d("VoiceInputTxn", "setComposingText(len=${text.length}) -> $ok ic=${ic?.hashCode()}")
            }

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
                lastCommitted = if (everReadable) partialText else ""
                segmentStart = lastCommitted.length
                segmentCommitted = ""
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.w("VoiceInputTxn", "composing broken (read=${if (readable == null) "null" else "ok"} write=$ok); switching to commit-delta from len=${lastCommitted.length}")
                }
            }
        } else {
            // Segment-aware delta mode. The engine's partials are cumulative;
            // map them onto segments: [0, segmentStart) = delivered (frozen,
            // went out with sends), [segmentStart, …) = the current box.
            if (partialText.length <= segmentStart) {
                return
            }
            val segmentText = partialText.substring(segmentStart)

            if (segmentCommitted.isEmpty()) {
                // Segment head: hold back sentence-end polish that belongs to
                // the DELIVERED text (the period after a send-completed
                // sentence). Commit once real words appear; skip pure
                // punctuation so the fresh box does not start with ". ".
                val firstWord = segmentText.indexOfFirst { !isPunctuationOrSpace(it) }
                if (firstWord < 0) {
                    segmentCommitted = segmentText
                    return
                }
                segmentStart += firstWord
                val head = segmentText.substring(firstWord)
                commitDelta(head)
                segmentCommitted = head
                lastCommitted = partialText
                return
            }

            if (segmentText.startsWith(segmentCommitted)) {
                // Extension of this segment: append the new words.
                val tail = segmentText.substring(segmentCommitted.length)
                if (tail.isNotEmpty()) {
                    commitDelta(tail)
                    segmentCommitted = segmentText
                }
                lastCommitted = partialText
            } else {
                // The engine rewrote its own recent words within this segment
                // ("prove" -> "process"): correct them in place. Only the
                // segment's own committed tail is touched — delivered text and
                // the rest of the box are never modified.
                val common = segmentText.commonPrefixWith(segmentCommitted)
                try {
                    liveConnection()?.deleteSurroundingText(segmentCommitted.length - common.length, 0)
                } catch (e: Exception) {
                    if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                        android.util.Log.w("VoiceInputTxn", "deleteSurroundingText failed: ${e.message}")
                    }
                }
                val tail = segmentText.substring(common.length)
                commitDelta(tail)
                segmentCommitted = segmentText
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.d("VoiceInputTxn", "segment correction: rewrote last ${segmentCommitted.length - common.length} chars")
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
            // Stop-time Final, segment-aware: append this segment's new suffix
            // (the final period, or words decoded after the last partial);
            // corrections of the segment are applied in place; anything before
            // segmentStart is delivered and never touched.
            if (text.length > segmentStart) {
                val segmentText = text.substring(segmentStart)
                val common = segmentText.commonPrefixWith(segmentCommitted)
                if (common.length < segmentCommitted.length) {
                    try {
                        liveConnection()?.deleteSurroundingText(segmentCommitted.length - common.length, 0)
                    } catch (e: Exception) {
                        if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                            android.util.Log.w("VoiceInputTxn", "deleteSurroundingText failed: ${e.message}")
                        }
                    }
                }
                commitDelta(segmentText.substring(common.length))
            } else if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                android.util.Log.w("VoiceInputTxn", "final revision dropped (delivered frozen at $segmentStart, final len=${text.length})")
            }
        } else {
            val ok = ic?.commitText(
                text,
                1
            )
            if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                android.util.Log.w("VoiceInputTxn", "commitText(len=${text.length}) -> $ok ic=${ic?.hashCode()}")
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