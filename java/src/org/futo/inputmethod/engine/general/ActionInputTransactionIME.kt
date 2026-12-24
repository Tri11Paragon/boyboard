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
     * Delta mode must NOT use the [ic] captured at transaction start: an app
     * that rebuilds its editor mid-transaction (Discord's send flow) keeps the
     * old object alive but orphaned — writes into it return true and land in
     * nothing (observed: commitText into it was invisible). Re-resolve the
     * live connection per write, exactly like the typing path
     * (RichInputConnection.updateConnection does before every operation).
     */
    private fun commitDelta(delta: String) {
        if (delta.isEmpty()) return
        val live = helper.getCurrentInputConnection() ?: ic
        val ok = live?.commitText(delta, 1)
        if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
            android.util.Log.w("VoiceInputTxn", "commitDelta(len=${delta.length}) [${delta.take(30)}] -> $ok ic=${live?.hashCode()} was=${ic?.hashCode()}")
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
            // Engine partials are cumulative, but the engine also corrects itself
            // mid-stream: later decodes can REWRITE text already committed
            // ("Ush" -> "Ah, shit it"). Diff against what we committed: keep the
            // longest common prefix, delete our divergent tail in the editor,
            // commit the replacement tail (correction semantics, like the
            // keyboard's own committed-revision flow — never re-dump the whole
            // text: everything before our transaction is not ours to touch).
            val common = partialText.commonPrefixWith(lastCommitted)
            if (common.length < lastCommitted.length) {
                try {
                    (helper.getCurrentInputConnection() ?: ic)?.deleteSurroundingText(lastCommitted.length - common.length, 0)
                } catch (e: Exception) {
                    if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                        android.util.Log.w("VoiceInputTxn", "deleteSurroundingText failed: ${e.message}")
                    }
                }
                if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                    android.util.Log.d("VoiceInputTxn", "correction: rewrote last ${lastCommitted.length - common.length} committed chars (partial len ${partialText.length})")
                }
            }
            val tail = partialText.substring(common.length)
            commitDelta(tail)
            lastCommitted = partialText
        }

        (ic as? InputConnectionInternalComposingWrapper)?.send()
    }

    override fun commit(text: String) {
        if (isFinished) return
        helper.requestCursorUpdate()
        isFinished = true
        if (composingBroken) {
            // Delta mode: the fallback commits already carried the text — same
            // diff as partials, so the Final's corrections land as a clean
            // rewrite of the divergent tail only.
            val common = text.commonPrefixWith(lastCommitted)
            if (common.length < lastCommitted.length) {
                try {
                    (helper.getCurrentInputConnection() ?: ic)?.deleteSurroundingText(lastCommitted.length - common.length, 0)
                } catch (e: Exception) {
                    if (org.futo.inputmethod.latin.BuildConfig.DEBUG) {
                        android.util.Log.w("VoiceInputTxn", "deleteSurroundingText failed: ${e.message}")
                    }
                }
            }
            commitDelta(text.substring(common.length))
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