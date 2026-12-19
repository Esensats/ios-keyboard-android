package org.iosclone.keyboard.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import org.iosclone.keyboard.clipboard.ClipboardDatabase
import org.iosclone.keyboard.clipboard.ClipboardManagerHelper
import org.iosclone.keyboard.layout.KeyboardMode
import org.iosclone.keyboard.service.IOSInputMethodService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Regression tests for issue #19: clipboard quick-paste timing and sensitive clips. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class ClipboardPrivacyTest {
    private val app get() = RuntimeEnvironment.getApplication()

    /**
     * Put a clip on the clipboard with a chosen wall-clock timestamp.
     * Robolectric's clipboard shadow stamps clips with uptime; rewrite the timestamp and
     * re-check, like a real Android clipboard service does when an app copies text.
     */
    private fun copy(
        h: TypingHarness,
        text: String,
        sensitive: Boolean = false,
        legacyKey: Boolean = false,
        timestamp: Long? = null
    ) {
        val clip = ClipData.newPlainText("test", text)
        if (sensitive) {
            val key = if (legacyKey) "android.content.extra.IS_SENSITIVE" else ClipDescription.EXTRA_IS_SENSITIVE
            clip.description.extras = PersistableBundle().apply { putBoolean(key, true) }
        }
        val cm = app.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(clip)
        setClipTimestamp(cm.primaryClipDescription!!, timestamp ?: System.currentTimeMillis())
        val field = IOSInputMethodService::class.java.getDeclaredField("clipboardHelper").apply { isAccessible = true }
        (field.get(h.service) as ClipboardManagerHelper).refresh()
    }

    private fun setClipTimestamp(description: ClipDescription, timestamp: Long) {
        try {
            ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType)
                .invoke(description, timestamp)
        } catch (_: Exception) {
            val field = ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }
            field.setLong(description, timestamp)
        }
    }

    private fun tapBarCentre(h: TypingHarness) {
        val st = h.strip
        val x = st.width / 2f
        val y = st.height / 2f
        st.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
        st.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, y, 0))
        h.idle(50)
    }

    private fun historyTexts() = ClipboardDatabase(app).getAllClips().map { it.text }

    @Test fun recentCopyOffersPasteAndExpires() {
        val h = TypingHarness { clipboardAutoSuggest = true; clipboardHistoryEnabled = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val text = "fresh copy for quick paste"
        copy(h, text, timestamp = System.currentTimeMillis() - 5_000)
        h.idle(200); h.settle()
        assertEquals("recent clip offered in clear text", text, h.service.quickPasteForTest())
        assertTrue(h.strip.hasQuickPasteOfferForTest())
        assertFalse(h.strip.quickPasteIsRedactedForTest())
        assertTrue("ordinary clip kept in history", historyTexts().contains(text))

        h.idle(ClipboardManagerHelper.OFFER_FOR_MS)
        assertNull("offer expires after OFFER_FOR_MS", h.service.quickPasteForTest())
        assertFalse(h.strip.hasQuickPasteOfferForTest())
    }

    @Test fun staleMissingAndFutureTimestampsDoNotOffer() {
        val h = TypingHarness { clipboardAutoSuggest = true; clipboardHistoryEnabled = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val now = System.currentTimeMillis()
        val cases = listOf(
            "stale" to (now - ClipboardManagerHelper.OFFER_FOR_MS - 1_000L),
            "very old" to (now - 60L * 60_000L),
            "missing" to 0L,
            "future" to (now + 60_000L),
            "boot clock" to SystemClock.elapsedRealtime().coerceAtLeast(1L)
        )
        for ((name, timestamp) in cases) {
            copy(h, "clip-$name", timestamp = timestamp)
            h.idle(200); h.settle()
            assertNull("$name clip must not be offered", h.service.quickPasteForTest())
            assertFalse("$name clip must not show an offer", h.strip.hasQuickPasteOfferForTest())
        }
    }

    @Test fun sensitiveClipIsNotSavedOrShownButExplicitPasteStillWorks() {
        val h = TypingHarness { clipboardAutoSuggest = true; clipboardHistoryEnabled = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val secret = "hunter2-example-secret"
        copy(h, secret, sensitive = true, timestamp = System.currentTimeMillis())
        h.idle(200); h.settle()

        assertTrue("sensitive clip not saved in history", historyTexts().none { it == secret })
        assertNull("no clear-text quick-paste text", h.service.quickPasteForTest())
        assertTrue("generic Paste offer shown", h.strip.hasQuickPasteOfferForTest())
        assertTrue("offer is redacted", h.strip.quickPasteIsRedactedForTest())

        tapBarCentre(h)
        assertEquals("explicit paste still works", secret, h.text)
        assertFalse("offer gone after paste", h.strip.hasQuickPasteOfferForTest())
        assertTrue("still not saved after paste", historyTexts().none { it == secret })
    }

    @Test fun sensitiveClipWithLegacyKeyIsAlsoRedacted() {
        val h = TypingHarness { clipboardAutoSuggest = true; clipboardHistoryEnabled = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val secret = "legacy-sensitive-token"
        copy(h, secret, sensitive = true, legacyKey = true, timestamp = System.currentTimeMillis())
        h.idle(200); h.settle()
        assertTrue(historyTexts().none { it == secret })
        assertNull(h.service.quickPasteForTest())
        assertTrue(h.strip.hasQuickPasteOfferForTest())
        assertTrue(h.strip.quickPasteIsRedactedForTest())
    }

    @Test fun sensitivePasteOfferExpires() {
        val h = TypingHarness { clipboardAutoSuggest = true; clipboardHistoryEnabled = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        copy(h, "one-time-code-482913", sensitive = true, timestamp = System.currentTimeMillis())
        h.idle(200); h.settle()
        assertTrue(h.strip.hasQuickPasteOfferForTest())
        h.idle(ClipboardManagerHelper.OFFER_FOR_MS + 1_000L)
        assertFalse("generic sensitive offer is short-lived", h.strip.hasQuickPasteOfferForTest())
        assertNull(h.service.quickPasteForTest())
    }

    @Test fun incognitoDoesNotPersistOrExposeClearClipboard() {
        val h = TypingHarness { incognitoMode = true; clipboardAutoSuggest = true; clipboardHistoryEnabled = true }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val text = "private clip from incognito"
        copy(h, text, timestamp = System.currentTimeMillis())
        h.idle(200); h.settle()
        assertTrue("incognito does not save clipboard history", historyTexts().none { it == text })
        assertNull("incognito hides clear clipboard text", h.service.quickPasteForTest())
        assertTrue("generic paste remains possible", h.strip.hasQuickPasteOfferForTest())
        assertTrue(h.strip.quickPasteIsRedactedForTest())
    }

    @Test fun passwordFieldDoesNotPersistOrExposeClearClipboard() {
        val h = TypingHarness(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD) {
            clipboardAutoSuggest = true; clipboardHistoryEnabled = true
        }
        h.service.onModeChange(KeyboardMode.LOWERCASE); h.settle()
        val text = "clip copied while in a password field"
        copy(h, text, timestamp = System.currentTimeMillis())
        h.idle(200); h.settle()
        assertTrue("password field does not save clipboard history", historyTexts().none { it == text })
        assertNull("password field hides clear clipboard text", h.service.quickPasteForTest())
        assertTrue("generic paste remains possible", h.strip.hasQuickPasteOfferForTest())
        assertTrue(h.strip.quickPasteIsRedactedForTest())
    }
}
