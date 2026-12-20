package org.iosclone.keyboard.ui

import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.iosclone.keyboard.clipboard.ClipKind
import org.iosclone.keyboard.view.InlineAutofillBar
import org.iosclone.keyboard.view.StripGeometry
import org.iosclone.keyboard.view.StripLayout
import org.iosclone.keyboard.view.StripLayoutInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Response lifetime: epochs, generations, indexed slots, timeout, staging, suspend, z-order. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class InlineAutofillBarTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val density get() = activity.resources.displayMetrics.density
    private val chipH = Math.round(36f * density)
    private val stripH = Math.round(46f * density)
    private val maxW = Math.round(280f * density)

    private var lastHost: FrameLayout? = null

    private fun layoutHost() {
        val host = lastHost ?: return
        host.measure(View.MeasureSpec.makeMeasureSpec(Math.round(393 * density), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(stripH, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, Math.round(393 * density), stripH)
    }

    private fun newBar(): InlineAutofillBar {
        val host = FrameLayout(activity)
        val bar = InlineAutofillBar(activity)
        bar.configure(stripH, chipH, maxW, density)
        host.addView(bar, FrameLayout.LayoutParams(Math.round(393 * density), stripH))
        activity.setContentView(host)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        lastHost = host
        layoutHost()
        return bar
    }

    private fun fakeView(w: Int, h: Int, tag: String = ""): View =
        View(activity).apply {
            layoutParams = ViewGroup.LayoutParams(w, h)
            contentDescription = tag
        }

    private fun slot(
        widthPx: Int = Math.round(150 * density),
        pinned: Boolean = false,
        inflate: (callback: (View?) -> Unit) -> Unit
    ) = InlineAutofillBar.BarSlot(
        pinned = pinned,
        minWidthPx = Math.round(48 * density),
        maxWidthPx = maxW,
        minHeightPx = chipH,
        maxHeightPx = chipH,
        inflate = inflate
    )

    private fun syncSlot(view: View?) = slot { cb -> cb(view) }

    private fun applyPlan(bar: InlineAutofillBar, rtl: Boolean = false) {
        val metrics = bar.chipMetrics()
        val plan = StripLayout.compute(StripLayoutInput(
            widthPx = Math.round(393 * density), density = density, rtl = rtl,
            configuredOrb = false, configuredClipboard = false, configuredTools = false, incognito = false,
            chips = metrics.map { org.iosclone.keyboard.view.ProviderChipMetric(it.widthPx, it.pinned) },
            inlinePending = bar.isPendingForTest(), reserveProviderPx = bar.reserveProviderPx,
            pasteKind = null, pasteNaturalWidths = emptyMap()
        ))
        bar.applyPlan(plan)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        layoutHost()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
    }

    @Test fun singleSuggestionIsActuallyCenteredInMeasuredLane() {
        val bar = newBar()
        val laneWidth = Math.round(393 * density)
        val chipW = Math.round(160 * density)
        val view = fakeView(chipW, chipH)
        bar.submitResponse(listOf(syncSlot(view)))
        applyPlan(bar)
        assertEquals(View.VISIBLE, view.visibility)
        val loc = IntArray(2); view.getLocationInWindow(loc)
        val barLoc = IntArray(2); bar.getLocationInWindow(barLoc)
        val relLeft = loc[0] - barLoc[0]
        assertEquals("single chip centered in real measured layout", (laneWidth - chipW) / 2, relLeft)
        assertEquals(chipW, view.width)
    }

    @Test fun emptyResponseClearsAndNewResponseRetiresOldImmediately() {
        val bar = newBar()
        val changes = ArrayList<Unit>()
        bar.onChipsChanged = { changes += Unit }
        val oldView = fakeView(Math.round(120 * density), chipH, "old")
        bar.submitResponse(listOf(syncSlot(oldView)))
        applyPlan(bar)
        assertNotNull("old view displayed", oldView.parent)
        assertTrue(bar.hasCommittedForTest())

        var pendingCallback: ((View?) -> Unit)? = null
        val newView = fakeView(Math.round(140 * density), chipH, "new")
        bar.submitResponse(listOf(slot { cb -> pendingCallback = cb }))
        // Old surface retired immediately and never left tappable while inflating.
        assertNull("old view detached on replacement", oldView.parent)
        assertFalse(bar.hasCommittedForTest())
        assertTrue(bar.isPendingForTest())
        assertNotNull(pendingCallback)
        applyPlan(bar)
        assertEquals(0, bar.stagedCountForTest())
        pendingCallback!!(newView)
        applyPlan(bar)
        assertNotNull("new view displayed", newView.parent)
        assertTrue(bar.hasCommittedForTest())
        assertEquals(1, bar.displayedViewsForTest().size)

        // Empty response clears everything and restores the strip owner.
        bar.submitResponse(emptyList())
        assertNull(newView.parent)
        assertFalse(bar.ownsStrip)
        assertFalse(bar.hasCommittedForTest())
        assertEquals(0, bar.stagedCountForTest())
    }

    @Test fun acceptedInflightViewStagesInAttachedInvisibleRow() {
        val bar = newBar()
        var cbSecond: ((View?) -> Unit)? = null
        val first = fakeView(Math.round(120 * density), chipH)
        bar.submitResponse(listOf(
            slot { cb -> cb(first) },
            slot { cb -> cbSecond = cb }
        ))
        // First slot is ready but the batch waits; it lives in an attached, INVISIBLE staging row.
        val parent = first.parent as? ViewGroup
        assertNotNull("staged view attached in current tree", parent)
        assertEquals(View.INVISIBLE, parent!!.visibility)
        assertTrue(parent.parent is InlineAutofillBar)
        assertEquals(View.INVISIBLE, first.visibility)
        assertFalse(bar.isPendingForTest().not())
        applyPlan(bar)
        assertNull("not displayed before batch commit", first.parent?.let { if (it === parent) null else it })
        cbSecond!!(fakeView(Math.round(130 * density), chipH))
        applyPlan(bar)
        assertEquals(View.VISIBLE, first.visibility)
        assertTrue(bar.hasCommittedForTest())
    }

    @Test fun timeoutCommitsPartialSuccessAndLateCallbacksAreIgnored() {
        val bar = newBar()
        val first = fakeView(Math.round(120 * density), chipH)
        var late: ((View?) -> Unit)? = null
        bar.submitResponse(listOf(
            slot { cb -> cb(first) },
            slot { cb -> late = cb }
        ))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertTrue("still waiting before 600ms", bar.isPendingForTest())
        assertFalse(bar.hasCommittedForTest())
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(120))
        assertFalse(bar.isPendingForTest())
        assertTrue(bar.hasCommittedForTest())
        assertEquals(1, bar.chipMetrics().size)
        val lateView = fakeView(Math.round(110 * density), chipH)
        late!!(lateView)
        assertNull("late callback never attaches", lateView.parent)
        assertEquals(1, bar.chipMetrics().size)
    }

    @Test fun invalidSpecsSkipInflateAndInvalidDimensionsNullThrowAreRejected() {
        val bar = newBar()
        var inflates = 0
        val badSpecs = listOf(
            InlineAutofillBar.BarSlot(true, 0, maxW, chipH, chipH) { inflates++; it(null) },
            InlineAutofillBar.BarSlot(false, maxW, Math.round(48 * density), chipH, chipH) { inflates++; it(null) },
            InlineAutofillBar.BarSlot(false, Math.round(48 * density), maxW, chipH + 2, chipH + 2) { inflates++; it(null) },
            InlineAutofillBar.BarSlot(false, Math.round(48 * density), maxW + 1, chipH, chipH) { inflates++; it(null) },
            InlineAutofillBar.BarSlot(false, -1, maxW, chipH, chipH) { inflates++; it(null) }
        )
        bar.submitResponse(badSpecs)
        assertEquals("bad specs never call inflate", 0, inflates)
        assertFalse(bar.hasCommittedForTest())
        assertFalse(bar.ownsStrip)

        // Null, exception, and invalid returned dimensions all fail cleanly.
        val invalidViews = listOf(
            fakeView(0, chipH),
            fakeView(-5, chipH),
            fakeView(maxW + 1, chipH),
            fakeView(Math.round(120 * density), chipH + 1),
            View(activity).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, chipH) }
        )
        val slots = ArrayList<InlineAutofillBar.BarSlot>()
        slots += slot { cb -> cb(null) }
        slots += slot { throw IllegalStateException("boom") }
        for (v in invalidViews) slots += slot { cb -> cb(v) }
        bar.submitResponse(slots)
        assertFalse(bar.hasCommittedForTest())
        assertEquals(0, bar.chipMetrics().size)
        assertEquals(0, bar.stagedCountForTest())
    }

    @Test fun duplicateCallbacksOnlyFirstCompletionCounts() {
        val bar = newBar()
        val first = fakeView(Math.round(120 * density), chipH, "first")
        val second = fakeView(Math.round(130 * density), chipH, "second")
        var cb: ((View?) -> Unit)? = null
        bar.submitResponse(listOf(slot { cb = it }))
        cb!!(first)
        cb!!(second)
        applyPlan(bar)
        assertTrue(bar.hasCommittedForTest())
        assertEquals(listOf(first), bar.displayedViewsForTest())
        assertNull(second.parent)
    }

    @Test fun clearAllCancelsTimeoutAndIgnoresLateCallbacksAndViews() {
        val bar = newBar()
        val delivered = fakeView(Math.round(120 * density), chipH)
        var lateView: ((View?) -> Unit)? = null
        val staged = fakeView(Math.round(110 * density), chipH)
        bar.submitResponse(listOf(slot { cb -> cb(staged) }, slot { cb -> lateView = cb }))
        assertNotNull(staged.parent)
        bar.clearAll()
        assertNull(staged.parent)
        assertEquals(0, bar.stagedCountForTest())
        lateView!!(delivered)
        assertNull(delivered.parent)
        assertFalse(bar.hasCommittedForTest())
        // Cancelled timeout must not commit anything later.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(800))
        assertFalse(bar.hasCommittedForTest())
    }

    @Test fun suspensionDetachesHeldViewsAndNewResponseWhileBlockedRestoresOnlyLatest() {
        val bar = newBar()
        val old = fakeView(Math.round(120 * density), chipH, "old")
        bar.submitResponse(listOf(syncSlot(old)))
        applyPlan(bar)
        assertNotNull(old.parent)
        bar.setSuspended(true)
        applyPlan(bar)
        assertNull("held view detached", old.parent)
        assertTrue(bar.isSuspendedForTest())
        // New response while suspended retires the old held generation.
        var cb: ((View?) -> Unit)? = null
        val fresh = fakeView(Math.round(140 * density), chipH, "fresh")
        bar.submitResponse(listOf(slot { cb = it }))
        applyPlan(bar)
        cb!!(fresh)
        applyPlan(bar)
        assertNull("new committed view held invisible", fresh.parent)
        bar.setSuspended(false)
        applyPlan(bar)
        assertNull("old generation never restored", old.parent)
        assertNotNull("latest generation restored", fresh.parent)
        assertFalse(bar.isSuspendedForTest())
    }

    @Test fun zOrderSetterAppliesToCurrentAndNewViews() {
        val bar = newBar()
        val calls = ArrayList<Pair<View, Boolean>>()
        bar.zOrderSetter = { v, on -> calls += v to on }
        val v1 = fakeView(Math.round(120 * density), chipH)
        bar.submitResponse(listOf(syncSlot(v1)))
        applyPlan(bar)
        assertTrue(calls.any { it.first === v1 && it.second })
        calls.clear()
        bar.setSurfacesOnTop(false)
        assertTrue(calls.any { it.first === v1 && !it.second })
        calls.clear()
        val v2 = fakeView(Math.round(140 * density), chipH)
        bar.clearAll()
        bar.submitResponse(listOf(syncSlot(v2)))
        applyPlan(bar)
        assertTrue("new view attaches with lowered z-order", calls.any { it.first === v2 && !it.second })
        calls.clear()
        bar.setSurfacesOnTop(true)
        assertTrue(calls.any { it.first === v2 && it.second })
    }

    @Test fun responseBeforeZeroWidthLayoutIsAcceptedAndDisplayedAfterLayout() {
        val host = FrameLayout(activity)
        val bar = InlineAutofillBar(activity)
        bar.configure(stripH, chipH, maxW, density)
        host.addView(bar, FrameLayout.LayoutParams(0, stripH))
        activity.setContentView(host)
        val v = fakeView(Math.round(120 * density), chipH)
        bar.submitResponse(listOf(syncSlot(v)))
        assertTrue(bar.hasCommittedForTest())
        // Later real layout attaches it when the service applies the measured plan.
        host.measure(View.MeasureSpec.makeMeasureSpec(Math.round(393 * density), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(stripH, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, Math.round(393 * density), stripH)
        applyPlan(bar)
        assertNotNull(v.parent)
        assertEquals(View.VISIBLE, v.visibility)
    }
}
