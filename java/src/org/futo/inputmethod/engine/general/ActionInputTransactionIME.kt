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
    private fun liveConnection(): android.view.inputmethod.InputConnection? {
        val live = helper.getCurrentInputConnection() ?: ic
        val liveHash = live?.hashCode()
        if (liveHash != lastLiveIc) {
            // The app rebuilt its editor again (another send). Our previously
            // committed words left with the old buffer — they are DELIVERED
            // (sent as the message). lastCommitted stays frozen as the
            // delivered baseline: suffix extensions flow into the fresh box,
            // revisions of the delivered prefix are dropped.
            if (lastLiveIc != null && lastCommitted.isNotEmpty()) {
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.w("VoiceInputTxn", "live ic changed $lastLiveIc -> $liveHash; delivered text frozen at len=${lastCommitted.length}")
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
                // the full text.
                lastCommitted = if (everReadable) partialText else ""
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.w("VoiceInputTxn", "composing broken (read=${if (readable == null) "null" else "ok"} write=$ok); switching to commit-delta from len=${lastCommitted.length}")
                }
            }
        } else {
            // Revisions policy: only extensions of the delivered text commit.
            // A partial that rewrites delivered words (engine mid-stream
            // correction, or punctuation polish after an utterance ends) is
            // dropped; the baseline advances silently so subsequent new words
            // still flow. Nothing is ever deleted: delivered text is not ours
            // to touch, and after a send it is not in the box anyway.
            if (partialText.startsWith(lastCommitted)) {
                val tail = partialText.substring(lastCommitted.length)
                if (tail.isNotEmpty()) {
                    commitDelta(tail)
                    lastCommitted = partialText
                }
            } else {
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.d("VoiceInputTxn", "revision dropped (delivered len=${lastCommitted.length}, partial len=${partialText.length})")
                }
                lastCommitted = partialText
            }
        }

        (ic as? InputConnectionInternalComposingWrapper)?.send()
    }

    override fun commit(text: String) {
        if (isFinished) return
        helper.requestCursorUpdate()
        isFinished = true
        if (composingBroken) {
            // Same revisions policy as partials: the stop-time Final usually
            // differs from the last partial by punctuation polish only. If it
            // extends the delivered text, append the suffix (e.g. the final
            // period); any rewrite of delivered words is dropped.
            if (text.startsWith(lastCommitted)) {
                commitDelta(text.substring(lastCommitted.length))
            } else if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                android.util.Log.w("VoiceInputTxn", "final revision dropped (delivered len=${lastCommitted.length}, final len=${text.length})")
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