package org.iosclone.keyboard.ui

import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import org.iosclone.keyboard.view.InlineContentClipView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Per-surface clip bounds in child coordinates for scroll, translation, offscreen and touch bounds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class InlineContentClipViewTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private class TouchView(ctx: Activity, w: Int, h: Int) : View(ctx) {
        var downs = 0
        var cancels = 0
        var ups = 0
        init { layoutParams = ViewGroup.LayoutParams(w, h); isClickable = true }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> downs++
                MotionEvent.ACTION_CANCEL -> cancels++
                MotionEvent.ACTION_UP -> ups++
            }
            return true
        }
    }

    @Test fun scrollViewportClipsEachSurfaceInItsOwnCoordinatesWithoutRedundantCalls() {
        val hsv = HorizontalScrollView(activity)
        val row = InlineContentClipView(activity)
        val clips = ArrayList<Pair<Int, Rect>>()
        row.clipSetter = { v, r -> clips += (v as View).id to Rect(r) }
        val child = View(activity).apply { id = 7; layoutParams = ViewGroup.LayoutParams(600, 100) }
        row.addView(child)
        hsv.addView(row, FrameLayout.LayoutParams(600, 100))
        activity.setContentView(FrameLayout(activity).apply { addView(hsv, FrameLayout.LayoutParams(200, 100)) })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
        hsv.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY))
        hsv.layout(0, 0, 200, 100)
        row.updateClips()
        // viewport at scrollX=0: child coords 0..200 visible
        assertEquals(7 to Rect(0, 0, 200, 100), clips.last())
        clips.clear()
        row.updateClips()
        assertTrue("unchanged viewport does not call setClipBounds again", clips.isEmpty())

        // Scroll to x=150: visible content range 150..350, in child coords 150..350.
        hsv.scrollTo(150, 0)
        row.updateClips()
        assertEquals(7 to Rect(150, 0, 350, 100), clips.last())
        clips.clear()
        // Scroll clamps to the right-hand range: tail of the child remains visible.
        hsv.scrollTo(700, 0)
        row.updateClips()
        assertEquals(Rect(400, 0, 600, 100), clips.last().second)
    }

    @Test fun externalViewportClipsTranslationAndNarrowLanes() {
        val row = InlineContentClipView(activity)
        val clips = ArrayList<Rect>()
        row.clipSetter = { _, r -> clips += Rect(r) }
        val child = View(activity).apply { layoutParams = ViewGroup.LayoutParams(300, 50) }
        row.addView(child)
        activity.setContentView(FrameLayout(activity).apply { addView(row, FrameLayout.LayoutParams(300, 100)) })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        row.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY))
        row.layout(0, 0, 300, 100)
        child.layout(0, 25, 300, 75)
        row.setExternalViewport(20, 0, 120, 100)
        assertEquals(Rect(20, 0, 120, 50), clips.last())
        row.setExternalViewport(0, 0, 0, 0)
        assertEquals(Rect(0, 0, 0, 0), clips.last())
    }

    @Test fun singleChipCentersInRealScrollViewLayout() {
        val hsv = HorizontalScrollView(activity)
        val row = InlineContentClipView(activity)
        row.setCenterSingle(true)
        val child = View(activity).apply { layoutParams = ViewGroup.LayoutParams(120, 50) }
        row.addView(child)
        hsv.addView(row, FrameLayout.LayoutParams(300, 100))
        activity.setContentView(FrameLayout(activity).apply { addView(hsv, FrameLayout.LayoutParams(300, 100)) })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        hsv.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY))
        hsv.layout(0, 0, 300, 100)
        row.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY))
        row.layout(0, 0, 300, 100)
        assertEquals("row keeps planned lane width under UNSPECIFIED ScrollView measure", 300, row.width)
        assertEquals("single chip centered in real layout", 90, child.left)
    }

    @Test fun touchLeavingViewportCancelsActiveChildGesture() {
        val row = InlineContentClipView(activity)
        val child = TouchView(activity, 300, 100)
        row.addView(child)
        activity.setContentView(FrameLayout(activity).apply { addView(row, FrameLayout.LayoutParams(300, 100)) })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        row.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY))
        row.layout(0, 0, 300, 100)
        row.setExternalViewport(0, 0, 120, 100)
        fun ev(a: Int, x: Float) = MotionEvent.obtain(0, 0, a, x, 50f, 0)
        assertTrue(row.dispatchTouchEvent(ev(MotionEvent.ACTION_DOWN, 40f)))
        assertTrue(row.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, 200f)))
        assertEquals("child receives CANCEL when gesture leaves viewport", 1, child.cancels)
        assertFalse("subsequent move after cancel is not delivered", row.dispatchTouchEvent(ev(MotionEvent.ACTION_MOVE, 220f)))
        assertEquals(0, child.ups)
    }

    @Test fun touchesInClippedOutAreaDoNotHitChildButInsideTouchesPassThrough() {
        val row = InlineContentClipView(activity)
        val child = TouchView(activity, 300, 100)
        row.addView(child)
        activity.setContentView(FrameLayout(activity).apply { addView(row, FrameLayout.LayoutParams(300, 100)) })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        row.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY))
        row.layout(0, 0, 300, 100)
        row.setExternalViewport(0, 0, 120, 100)
        fun ev(x: Float) = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, 50f, 0)
        assertFalse("touch in clipped-out area refused", row.dispatchTouchEvent(ev(200f)))
        assertEquals(0, child.downs)
        assertTrue("touch inside viewport passes to provider view", row.dispatchTouchEvent(ev(40f)))
        assertEquals(1, child.downs)
    }

    @Test fun singleChipCentersAndMultiRowStartsAtLogicalStartInRtl() {
        val row = InlineContentClipView(activity)
        row.setRtl(true)
        val a = View(activity).apply { layoutParams = ViewGroup.LayoutParams(80, 50) }
        val b = View(activity).apply { layoutParams = ViewGroup.LayoutParams(80, 50) }
        row.addView(a); row.addView(b)
        activity.setContentView(FrameLayout(activity).apply { addView(row, FrameLayout.LayoutParams(200, 60)) })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        row.measure(View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY))
        row.layout(0, 0, 200, 60)
        // RTL: first logical chip is at the right edge, 6dp gap, second left of it.
        val gap = Math.round(6f * activity.resources.displayMetrics.density)
        assertEquals(200, a.right)
        assertEquals(200 - 80, a.left)
        assertEquals(a.left - gap, b.right)
    }
}
