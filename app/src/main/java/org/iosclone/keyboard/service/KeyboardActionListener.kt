package org.iosclone.keyboard.service

import android.graphics.RectF
import org.iosclone.keyboard.dictionary.Trie
import org.iosclone.keyboard.layout.KeyDefinition
import org.iosclone.keyboard.layout.KeyboardMode

interface KeyboardActionListener {
    fun onKey(key: KeyDefinition)
    fun onText(text: String, touchX: Float = -1f, touchY: Float = -1f)
    fun onDelete()
    fun onShiftToggle()
    fun onModeChange(mode: KeyboardMode)

    /** Globe tapped: switch to the next added keyboard. */
    fun onLanguageSwitch()
    fun onLanguageSelected(language: org.iosclone.keyboard.layout.LanguageLayout)
    fun onOneHandedModeChange(oneHandedMode: org.iosclone.keyboard.layout.OneHandedMode)
    fun onEmojiPickerRequested()
    fun onCursorMoved(deltaSteps: Int)
    fun onGlideTypingCompleted(candidates: List<String>)
    fun getDictionaryTrie(): Trie?

    /** Shape-based glide decoder for the active language (null until loaded). */
    fun getGlideDecoder(): org.iosclone.keyboard.gesture.GlideTypingDecoder? = null
    /** Bigram counts after the previous word, to rank glide candidates. */
    fun getGlideContext(): ((String) -> Long)? = null

    /** Globe or emoji key held: show the keyboard menu anchored at [anchor] (view coordinates). */
    fun onGlobeLongPress(anchor: RectF) {}

    /** "⋯" tapped on a wide screen: show Split / Full. */
    fun onLayoutMenuRequested(anchor: RectF) {}

    /** Trackpad moved vertically by [lines] (negative = up). */
    fun onCursorMovedVertical(lines: Int) {}

    /** Accent bar shown/updated (items != null) or hidden (items == null). */
    fun onAccentBar(items: List<String>?, selectedIndex: Int) {}
    /** Drag left from ⌫: select the last [words] words (0 = none). */
    fun onDeleteSwipe(words: Int) {}
    /** Drag from ⌫ ended: delete the selected words, or put the cursor back. */
    fun onDeleteSwipeEnd(delete: Boolean) {}
    /** Which accent-bar letter is under the finger (screen x), if the bar is showing. */
    fun accentIndexAt(screenX: Float): Int? = null

    /** Space-bar trackpad started or ended. */
    fun onTrackpadStateChanged(active: Boolean) {}

    /** Cached P(next letter | current prefix and context) for predictive key hitboxes, or null for static geometry. */
    fun getPredictiveCharProbabilities(): Map<Char, Double>? = null
    /** Trackpad on and a second finger down (iOS): moving now selects text. */
    fun onTrackpadSelecting(active: Boolean) {}
}
