package org.iosclone.keyboard.ui

import android.os.Bundle
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlinePresentationSpec
import org.iosclone.keyboard.service.IOSInputMethodService
import org.iosclone.keyboard.view.InlineAutofillBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Service-level response-before-view pending storage/clear and real-overlap z-order. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class InlineAutofillServiceLifecycleTest {
    private fun fieldInfo() = EditorInfo().apply { inputType = EditorInfo.TYPE_CLASS_TEXT }

    private fun fakeSuggestion(widthPx: Int, heightPx: Int): InlineSuggestion {
        val spec = InlinePresentationSpec.Builder(Size(widthPx, heightPx), Size(600, heightPx))
            .setStyle(Bundle()).build()
        val info = InlineSuggestionInfo::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        InlineSuggestionInfo::class.java.getDeclaredField("mInlinePresentationSpec").apply { isAccessible = true }.set(info, spec)
        InlineSuggestionInfo::class.java.getDeclaredField("mPinned").apply { isAccessible = true }.setBoolean(info, false)
        val sug = InlineSuggestion::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        InlineSuggestion::class.java.getDeclaredField("mInfo").apply { isAccessible = true }.set(sug, info)
        return sug
    }

    private fun fakeResponse(count: Int = 1): InlineSuggestionsResponse {
        val resp = InlineSuggestionsResponse::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val dm = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val chipH = Math.round(36f * dm)
        val list = (1..count).map { fakeSuggestion(Math.round(120f * dm), chipH) }
        InlineSuggestionsResponse::class.java.getDeclaredField("mInlineSuggestions").apply { isAccessible = true }.set(resp, list)
        return resp
    }

    private fun service(): IOSInputMethodService {
        val s = Robolectric.setupService(IOSInputMethodService::class.java)
        s.onStartInput(fieldInfo(), false)
        // Simulate the framework calling the response before onCreateInputView: input is
        // active/visible even though the view tree has not been created yet.
        IOSInputMethodService::class.java.getDeclaredField("inputActive").apply { isAccessible = true }.setBoolean(s, true)
        IOSInputMethodService::class.java.getDeclaredField("windowHiddenState").apply { isAccessible = true }.setBoolean(s, false)
        return s
    }

    private fun field(s: IOSInputMethodService, name: String): Any? =
        IOSInputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(s)

    @Test fun responseBeforeInputViewIsStoredAndConsumedOnInitialCreation() {
        val s = service()
        val dm = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val chipH = Math.round(36f * dm)
        val chipW = Math.round(120f * dm)
        val fake = View(RuntimeEnvironment.getApplication()).apply {
            layoutParams = ViewGroup.LayoutParams(chipW, chipH)
        }
        s.inlineSlotsFactoryForTest = {
            listOf(InlineAutofillBar.BarSlot(false, chipW, chipW, chipH, chipH) { cb -> cb(fake) })
        }
        assertNull("initial service has no root yet", field(s, "rootFrame"))
        assertTrue(s.onInlineSuggestionsResponse(fakeResponse(1)))
        val pending = field(s, "pendingInlineSlots") as? List<*>
        assertNotNull("response stored before view creation", pending)
        assertEquals(1, pending!!.size)
        val root = s.onCreateInputView()
        assertNotNull(root)
        val bar = field(s, "inlineBar") as InlineAutofillBar
        assertTrue("pending response submitted to created bar", bar.generationForTest() >= 1L)
        assertNull("pending cleared after initial consume", field(s, "pendingInlineSlots"))
        assertNull("valid pending slot waits for layout before attaching", fake.parent)
        val metrics = RuntimeEnvironment.getApplication().resources.displayMetrics
        root.measure(
            View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
        s.inlineSyncForTest()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertNotNull("pending suggestion attaches after initial layout", fake.parent)
        assertTrue("pending suggestion is displayed", bar.displayedViewsForTest().contains(fake))
        assertTrue("bar committed the valid pending suggestion", bar.hasCommittedForTest())
    }

    @Test fun pendingResponseIsClearedByNewFieldAndByReplacement() {
        val s = service()
        assertTrue(s.onInlineSuggestionsResponse(fakeResponse(1)))
        assertNotNull(field(s, "pendingInlineSlots"))
        // New input field clears pending before view creation.
        s.onStartInput(fieldInfo(), false)
        assertNull("new field clears pending response", field(s, "pendingInlineSlots"))
        val root = s.onCreateInputView()
        assertNotNull(root)
        val bar = field(s, "inlineBar") as InlineAutofillBar
        assertEquals("cleared pending not submitted on creation", 0L, bar.generationForTest())
        // A replacement view also drops any pending response while old refs are cleared.
        val dm = RuntimeEnvironment.getApplication().resources.displayMetrics.density
        val h = (4 * dm).toInt()
        val pendingField = IOSInputMethodService::class.java.getDeclaredField("pendingInlineSlots").apply { isAccessible = true }
        val slot = InlineAutofillBar.BarSlot(false, 48, 300, h, h) { cb -> cb(null) }
        pendingField.set(s, listOf(slot))
        val epochField = IOSInputMethodService::class.java.getDeclaredField("pendingSlotsInputEpoch").apply { isAccessible = true }
        epochField.setLong(s, s.inlineEpochsForTest()[0])
        s.onCreateInputView()
        assertNull("replacement clears pending response", field(s, "pendingInlineSlots"))
        val newBar = field(s, "inlineBar") as InlineAutofillBar
        assertEquals("replacement does not submit stale pending", 0L, newBar.generationForTest())
    }

    @Test fun realKeyPopupOverlapLowersInlineSurfacesAndRestoresWhenGone() {
        val h = TypingHarness()
        h.service.onModeChange(org.iosclone.keyboard.layout.KeyboardMode.LOWERCASE)
        h.settle()
        val bar = h.service.inlineBarForTest()!!
        val dm = h.root.resources.displayMetrics.density
        val chipH = Math.round(36f * dm)
        val fake = View(h.root.context).apply {
            layoutParams = ViewGroup.LayoutParams(Math.round(250f * dm), chipH)
        }
        bar.submitResponse(listOf(InlineAutofillBar.BarSlot(
            false, Math.round(48f * dm), bar.maxChipWidthPx, chipH, chipH,
            inflate = { cb -> cb(fake) }
        )))
        h.idle(120); h.settle()
        assertTrue("chip displayed", fake.parent != null)
        assertTrue(bar.surfacesOnTopForTest())
        val keys = h.keyboard.layout!!.rows.first()
        val key = keys[keys.size / 2]
        val overlay = h.service.keyPopupOverlayForTest()!!
        overlay.showMagnifier(key, h.keyboard)
        h.idle(80); h.settle()
        h.service.inlineSyncForTest(); h.idle(60)
        val bounds = android.graphics.RectF()
        val active = overlay.activePopupBounds(bounds)
        assertTrue(active)
        assertFalse("real popup overlap lowers remote surfaces", bar.surfacesOnTopForTest())
        overlay.hideMagnifier(); h.idle(80); h.settle()
        h.service.inlineSyncForTest(); h.idle(60)
        assertTrue("surfaces restored on top after popup hides", bar.surfacesOnTopForTest())
    }

}
