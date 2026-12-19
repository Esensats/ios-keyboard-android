package org.iosclone.keyboard.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import org.iosclone.keyboard.clipboard.ClipKind
import org.iosclone.keyboard.clipboard.ClipState
import org.iosclone.keyboard.clipboard.ClipboardManagerHelper
import org.iosclone.keyboard.service.IOSInputMethodService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Quick-paste dispatch: exact raw text, code heuristic, redacted editor paste, tap races. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class QuickPasteContractTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var rec: RecordingInputConnection

    private fun harness(inputType: Int = EditorInfo.TYPE_CLASS_TEXT): TypingHarness {
        val h = TypingHarness(
            inputType = inputType,
            configure = { clipboardAutoSuggest = true; clipboardHistoryEnabled = true },
            wrapIc = { base -> RecordingInputConnection(base).also { rec = it } }
        )
        h.service.onModeChange(org.iosclone.keyboard.layout.KeyboardMode.LOWERCASE)
        h.settle()
        return h
    }

    private fun setTimestamp(d: ClipDescription, ts: Long) {
        try {
            ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(d, ts)
        } catch (_: Exception) {
            val f = ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }
            f.setLong(d, ts)
        }
    }

    private fun helper(h: TypingHarness): ClipboardManagerHelper {
        val f = IOSInputMethodService::class.java.getDeclaredField("clipboardHelper").apply { isAccessible = true }
        return f.get(h.service) as ClipboardManagerHelper
    }

    private fun putClip(h: TypingHarness, text: String, ts: Long = System.currentTimeMillis() - 1000, sensitive: Boolean = false) {
        val cm = app.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("test", text)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        setTimestamp(cm.primaryClipDescription!!, ts)
        val hl = helper(h)
        hl.resetCountersForTest()
        hl.onClipboardChangedForTest()
        h.idle(120); h.settle()
    }

    private fun tapChip(h: TypingHarness) {
        val chip = h.pasteChip
        val x = chip.width / 2f; val y = chip.height / 2f
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, y, 0))
        h.idle(80)
    }

    private fun historyTexts() = org.iosclone.keyboard.clipboard.ClipboardDatabase(app).getAllClips().map { it.text }

    @Test fun ordinaryPasteCommitsExactRawTextNotPreviewAndOnlyOnce() {
        val h = harness()
        h.field.filters = arrayOf()
        val raw = "  hello\nworld\t!  " + "z".repeat(200)
        putClip(h, raw)
        val offer = h.service.clipStateForTest() as ClipState.Offer
        assertEquals(ClipKind.ORDINARY, offer.kind)
        assertTrue(offer.preview!!.startsWith("hello world ! zzz"))
        assertTrue(offer.preview!!.codePointCount(0, offer.preview!!.length) <= 160)
        assertTrue("preview differs from raw", offer.preview != raw)
        tapChip(h)
        assertEquals(listOf(raw), rec.commits)
        assertEquals("exact raw text inserted", raw, h.text)
        assertNull("offer consumed after dispatch", h.service.clipStateForTest().let { if (it is ClipState.None) null else it })
        assertFalse(h.pasteChip.hasOfferForTest())
        assertTrue(rec.actions.isEmpty())
    }

    @Test fun ordinary100kTextWithWhitespaceIsPastedWholeAndPreviewStaysSmall() {
        val h = harness()
        h.field.filters = arrayOf()
        val builder = StringBuilder()
        while (builder.length < 100_000) builder.append("Line\t with  spaces\n")
        val raw = builder.substring(0, 100_000)
        putClip(h, raw)
        val offer = h.service.clipStateForTest() as ClipState.Offer
        assertTrue(offer.preview!!.codePointCount(0, offer.preview!!.length) <= 160)
        assertFalse("preview never contains raw newlines", offer.preview!!.contains('\n'))
        tapChip(h)
        assertEquals(listOf(raw), rec.commits)
        assertEquals(raw.length, h.text.length)
        assertEquals(raw, h.text)
    }

    @Test fun commitTextFalseKeepsOfferUntilExpiryWithoutRetryOrTimer() {
        val h = harness()
        rec.commitResult = false
        putClip(h, "retryable text", ts = System.currentTimeMillis() - 118_000)

        tapChip(h)
        assertEquals(1, rec.commits.size)
        assertTrue("offer kept after known dispatch failure", h.service.hasQuickPasteOfferForTest())
        assertTrue(h.pasteChip.hasOfferForTest())
        h.idle(400)
        assertEquals("no timer retry", 1, rec.commits.size)
        h.idle(1500)
        assertFalse("offer expires at its original deadline", h.service.hasQuickPasteOfferForTest())
        assertEquals(1, rec.commits.size)
    }

    @Test fun verifiedCodeCommitsExactRawOnceNeverCachesOrShowsDigitsInPreview() {
        val h = harness()
        val raw = " ١٢٣\u00A0456 "
        putClip(h, raw)
        val offer = h.service.clipStateForTest() as ClipState.Offer
        assertEquals(ClipKind.CODE, offer.kind)
        assertNull("code offer has no preview", offer.preview)
        assertTrue("code not saved to history", historyTexts().none { it == raw })
        tapChip(h)
        assertEquals(listOf(raw), rec.commits)
        assertTrue("code uses one commitText, never editor Paste", rec.actions.isEmpty())
        assertEquals(raw, h.text)
        assertFalse(h.service.hasQuickPasteOfferForTest())
        assertTrue("code never reaches history after paste", historyTexts().none { it == raw.trim() })
    }

    @Test fun redactedNeverReadsPayloadOnlyAsksEditorToPasteAndTrueClearsOffer() {
        val h = harness()
        val secret = "hunter2-example-secret"
        putClip(h, secret, sensitive = true)
        assertEquals("flagged clip payload never read", 0, helper(h).payloadReads)
        assertTrue(h.service.quickPasteRedactedForTest())
        tapChip(h)
        assertEquals(0, helper(h).payloadReads)
        assertEquals(listOf(android.R.id.paste), rec.actions)
        assertTrue("never commitText for redacted", rec.commits.isEmpty())
        assertFalse("true dispatch status consumes offer", h.service.hasQuickPasteOfferForTest())
        assertFalse(h.pasteChip.hasOfferForTest())
        // Mock editor performed paste from the system clipboard; still never in history.
        assertTrue(historyTexts().none { it == secret })
    }

    @Test fun redactedFalseKeepsOfferWithNoFallbackOrRetryAndExpires() {
        val h = harness()
        rec.actionResult = false
        putClip(h, "marked-private", sensitive = true, ts = System.currentTimeMillis() - 118_000)
        tapChip(h)
        assertEquals(listOf(android.R.id.paste), rec.actions)
        assertTrue(rec.commits.isEmpty())
        assertTrue("false keeps offer", h.service.hasQuickPasteOfferForTest())
        h.idle(500)
        assertEquals("no automatic retry", 1, rec.actions.size)
        assertEquals("no commitText fallback", 0, rec.commits.size)
        h.idle(2000)
        assertFalse(h.service.hasQuickPasteOfferForTest())
    }

    @Test fun editorIgnoringTruePasteIsNotConfirmedOrBypassed() {
        val h = harness()
        rec.actionResult = true
        rec.ignoreEditorPaste = true
        putClip(h, "marked-private-ignore", sensitive = true)
        tapChip(h)
        assertEquals(listOf(android.R.id.paste), rec.actions)
        assertTrue("never both commands", rec.commits.isEmpty())
        assertEquals("editor ignored paste; field stays empty", "", h.text)
        assertFalse("we do not inspect or retry; dispatch status clears offer", h.service.hasQuickPasteOfferForTest())
        assertFalse(h.pasteChip.hasOfferForTest())
    }

    @Test fun fingerDownOnAMustNotPasteBOnRelease() {
        val h = harness()
        putClip(h, "copy A")
        val chip = h.pasteChip
        val x = chip.width / 2f; val y = chip.height / 2f
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
        // B arrives between DOWN and UP.
        putClip(h, "copy B", ts = System.currentTimeMillis() - 500)
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, y, 0))
        h.idle(60)
        assertTrue("no command for stale A", rec.commits.isEmpty())
        assertTrue(rec.actions.isEmpty())
        assertEquals("", h.text)
        assertNotNull("B offer remains available", h.service.clipStateForTest() as? ClipState.Offer)
        // A fresh tap pastes B (new identity).
        tapChip(h)
        assertEquals(listOf("copy B"), rec.commits)
        assertEquals("copy B", h.text)
    }

    @Test fun tapEpochChangeBetweenDownAndUpAbortsCommand() {
        val h = harness()
        putClip(h, "epoch text")
        val chip = h.pasteChip
        val x = chip.width / 2f; val y = chip.height / 2f
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
        val info = EditorInfo().apply { inputType = EditorInfo.TYPE_CLASS_TEXT }
        h.service.onStartInput(info, false)
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, y, 0))
        h.idle(60)
        assertTrue("field/input epoch mismatch aborts", rec.commits.isEmpty() && rec.actions.isEmpty())
        assertEquals("", h.text)
    }

    @Test fun tapRevalidationAbortsWhenSettingsMaskMetadataOrDeadlineChanged() {
        val h = harness()
        putClip(h, "revalidate")
        // Metadata timestamp changed without a new clipboard event.
        val cm = app.getSystemService(ClipboardManager::class.java)
        setTimestamp(cm.primaryClipDescription!!, System.currentTimeMillis() - 9999)
        tapChip(h)
        assertTrue(rec.commits.isEmpty())
        assertEquals("", h.text)
        assertTrue(h.service.hasQuickPasteOfferForTest())

        // Settings off hides/refuses paste even if clicked.
        h.prefs.clipboardAutoSuggest = false
        h.service.hashCode() // keep service alive
        helper(h).onContextChanged(); h.idle(100); h.settle()
        assertFalse(h.service.hasQuickPasteOfferForTest())
        h.prefs.clipboardAutoSuggest = true
        helper(h).refresh(); h.idle(100); h.settle()

        // Expired monotonic deadline aborts.
        val offer = h.service.clipStateForTest() as ClipState.Offer
        val oldRaw = "revalidate"
        // Force expiry via helper refresh after a past-timestamp copy.
        putClip(h, oldRaw, ts = System.currentTimeMillis() - 119_500)
        val chip = h.pasteChip
        val x = chip.width / 2f; val y = chip.height / 2f
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, y, 0))
        h.idle(1000)
        chip.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, y, 0))
        h.idle(60)
        assertTrue("expired offer never pastes", rec.commits.isEmpty())
    }

    @Test fun appPasteDigestSuppressionAndFreshIdenticalRecopyIsOfferedAgain() {
        val h = harness()
        val text = "see you at 8"
        putClip(h, text)
        assertEquals(text, (h.service.clipStateForTest() as ClipState.Offer).preview)
        // App's own paste inserts the same tail; noticeAppPaste compares digest only.
        h.ic.commitText(text, 1); h.idle(40)
        val end = h.field.text.length
        h.service.onUpdateSelection(end - text.length, end - text.length, end, end, -1, -1)
        h.idle(80)
        assertFalse("app paste consumes the offer", h.service.hasQuickPasteOfferForTest())
        // Fresh copy of identical text is a new identity and offered again.
        putClip(h, text, ts = System.currentTimeMillis() - 100)
        val second = h.service.clipStateForTest() as ClipState.Offer
        assertEquals(ClipKind.ORDINARY, second.kind)
        assertEquals(text, second.preview)
    }

    @Test fun noPlaintextPastedCacheStoredOnServiceOrHelper() {
        val h = harness()
        val raw = "  secret-ish\npayload\tstring  "
        putClip(h, raw)
        tapChip(h)
        assertEquals(raw, h.text)
        fun collectStrings(obj: Any, out: MutableList<String>, depth: Int) {
            if (depth > 2) return
            var cls: Class<*>? = obj.javaClass
            while (cls != null && cls != Any::class.java) {
                for (f in cls.declaredFields) {
                    if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                    try {
                        f.isAccessible = true
                        val v = f.get(obj)
                        if (v is String) out += v
                        else if (v is Map<*, *>) for ((k, value) in v) {
                            if (k is String) out += k
                            if (value is String) out += value
                        }
                    } catch (_: Exception) {}
                }
                cls = cls.superclass
            }
        }
        val strings = ArrayList<String>()
        collectStrings(h.service, strings, 0)
        collectStrings(helper(h), strings, 0)
        assertTrue("raw text not retained in any service/helper String field", strings.none { it == raw || it.contains("secret-ish") })
        for (f in IOSInputMethodService::class.java.declaredFields) {
            assertFalse("no pastedClip cache field", f.name.contains("pastedClip", ignoreCase = true))
        }
    }
}
