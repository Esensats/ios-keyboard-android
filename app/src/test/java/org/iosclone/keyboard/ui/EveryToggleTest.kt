package org.iosclone.keyboard.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import org.iosclone.keyboard.clipboard.ClipboardDatabase
import org.iosclone.keyboard.layout.KeyType
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each typing toggle, flipped while the keyboard is open, changes what actually happens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class EveryToggleTest {
    private fun live(h: TypingHarness, change: KeyboardPreferences.() -> Unit) { h.prefs.change(); h.settle() }

    @Test fun autoCapitalization() {
        val h = TypingHarness()
        h.type("hi. ok ")
        assertEquals("Hi. Ok ", h.text)
        live(h) { autoCapitalizationEnabled = false }
        h.type("no caps. here ")
        assertEquals("Hi. Ok no caps. here ", h.text)
    }

    /** Issue #5: with Auto-Capitalization off, the keyboard opens lowercase even in fields that ask for caps. */
    @Test fun autoCapitalizationOff_opensLowercase() {
        val caps = android.view.inputmethod.EditorInfo.TYPE_CLASS_TEXT or android.view.inputmethod.EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
        for (flags in listOf(caps, caps or android.view.inputmethod.EditorInfo.TYPE_TEXT_FLAG_CAP_WORDS,
                android.view.inputmethod.EditorInfo.TYPE_CLASS_TEXT or android.view.inputmethod.EditorInfo.TYPE_TEXT_FLAG_CAP_CHARACTERS)) {
            val h = TypingHarness(flags) { autoCapitalizationEnabled = false }
            h.type("hello there. ok")
            assertEquals("hello there. ok", h.text)
        }
        val on = TypingHarness(caps) { autoCapitalizationEnabled = true }
        on.type("hello")
        assertEquals("Hello", on.text)
    }

    @Test fun doubleSpacePeriod() {
        val h = TypingHarness()
        h.type("yes  ")
        assertEquals("Yes. ", h.text)
        live(h) { doubleSpacePeriodEnabled = false }
        h.type("no  ")
        assertEquals("Yes. No  ", h.text)
    }

    @Test fun autocorrectAndPredictionsLive() {
        val h = TypingHarness()
        h.type("teh ")
        assertEquals("The ", h.text)
        assertTrue(h.suggestions.any { it.isNotBlank() })
        live(h) { autocorrectEnabled = false; predictiveTextEnabled = false }
        h.type("teh ")
        assertEquals("The teh ", h.text)
        assertTrue(h.suggestions.toString(), h.suggestions.all { it.isBlank() })
    }

    @Test fun glideTypingToggle() {
        val h = TypingHarness()
        fun swipe(word: String) {
            val keys = word.map { h.keyLabeled(it.toString()) }
            val d = h.root.resources.displayMetrics.density
            val start = keys.first().bounds
            val path = ArrayList<Pair<Float, Float>>()
            for (ki in 1 until keys.size) {
                val a = keys[ki - 1].bounds; val b = keys[ki].bounds
                if (a == b) continue
                for (i in 1..6) {
                    val x = a.centerX() + (b.centerX() - a.centerX()) * i / 6f
                    val y = a.centerY() + (b.centerY() - a.centerY()) * i / 6f
                    path += ((x - start.centerX()) / d) to ((y - start.centerY()) / d)
                }
            }
            h.gesture(keys.first(), path)
        }
        swipe("hello")
        assertTrue(h.text, h.text.trim().equals("hello", true))
        live(h) { gestureTypingEnabled = false }
        val before = h.text
        swipe("hello")
        assertTrue("no word when glide is off: [${h.text}]", h.text.length - before.length <= 1)
    }

    @Test fun spaceTrackpadToggle() {
        val h = TypingHarness()
        h.type("abc")
        h.gesture(h.keyOf(KeyType.SPACE), emptyList(), holdMs = 700)
        assertEquals("Abc", h.text)                                  // held: trackpad, no space
        live(h) { spacebarTrackpadEnabled = false; spaceSwipeCursor = false }
        h.gesture(h.keyOf(KeyType.SPACE), emptyList(), holdMs = 700)
        assertEquals("Abc ", h.text)                                 // off: it's just a space
    }

    @Test fun clipboardHistoryToggle() {
        val h = TypingHarness()
        val cm = h.service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val db = ClipboardDatabase(h.service)
        db.clearAll()
        val helperField = org.iosclone.keyboard.service.IOSInputMethodService::class.java.getDeclaredField("clipboardHelper").apply { isAccessible = true }
        val helper = helperField.get(h.service) as org.iosclone.keyboard.clipboard.ClipboardManagerHelper
        fun copy(text: String, ts: Long) {
            cm.setPrimaryClip(ClipData.newPlainText("t", text))
            // Robolectric stamps uptime; give a plausible wall-clock timestamp for v2 validation.
            val desc = cm.primaryClipDescription!!
            try {
                android.content.ClipDescription::class.java.getMethod("setTimestamp", java.lang.Long.TYPE).invoke(desc, ts)
            } catch (_: Exception) {
                android.content.ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }.setLong(desc, ts)
            }
            helper.onClipboardChangedForTest()
            h.idle(100); h.settle()
        }
        val now = System.currentTimeMillis()
        copy("first clip", now - 2000)
        assertTrue(db.getAllClips().any { it.text == "first clip" })
        live(h) { clipboardHistoryEnabled = false }
        copy("secret clip", now - 1000)
        assertTrue(db.getAllClips().none { it.text == "secret clip" })
    }

    @Test fun soundAndHapticsAreReadOnEveryKey() {
        // The keyboard view asks the preferences on each press (no caching to go stale).
        val h = TypingHarness()
        live(h) { soundEnabled = false; hapticsEnabled = false }
        assertTrue(!h.keyboard.preferences.soundEnabled && !h.keyboard.preferences.hapticsEnabled)
        live(h) { soundEnabled = true; hapticsEnabled = true; keyPopupsEnabled = false }
        assertTrue(h.keyboard.preferences.soundEnabled && h.keyboard.preferences.hapticsEnabled && !h.keyboard.preferences.keyPopupsEnabled)
    }
}
