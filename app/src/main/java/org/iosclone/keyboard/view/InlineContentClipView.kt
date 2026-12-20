package org.iosclone.keyboard.view

import android.content.Context
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.HorizontalScrollView
import java.util.IdentityHashMap

/**
 * Horizontal row of inline suggestion views that clips each remote surface in its own
 * coordinates to this row's visible viewport (scroll, translation, offscreen, narrow).
 * It never intercepts touches inside the viewport; touches in clipped-out regions are
 * refused before reaching a child. Surface calls go through [clipSetter] so this class
 * is safe on API < 30; production provides the [android.widget.inline.InlineContentView]
 * lambda only on API 30+.
 */
class InlineContentClipView(context: Context) : ViewGroup(context) {

    var clipSetter: ((View, Rect) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val gap = StripGeometry.px(StripGeometry.CHIP_GAP_DP.toFloat(), d)
    private val viewport = Rect()
    private val externalViewport = Rect()
    private var useExternalViewport = false
    private var rtl = false
    private var centerSingle = false
    private val lastClips = IdentityHashMap<View, IntArray>()
    private var scrollListener: ViewTreeObserver.OnScrollChangedListener? = null
    private var activeTouchGesture = false
    private val tmp = Rect()

    init {
        clipChildren = true
        clipToPadding = true
        setWillNotDraw(false)
    }

    fun setRtl(value: Boolean) {
        if (rtl != value) { rtl = value; requestLayout(); invalidate() }
    }

    fun setCenterSingle(value: Boolean) {
        if (centerSingle != value) { centerSingle = value; requestLayout(); invalidate() }
    }

    fun setExternalViewport(left: Int, top: Int, right: Int, bottom: Int) {
        useExternalViewport = true
        if (externalViewport.left != left || externalViewport.top != top ||
            externalViewport.right != right || externalViewport.bottom != bottom) {
            externalViewport.set(left, top, right, bottom)
            updateClips()
        }
    }

    fun clearExternalViewport() {
        if (useExternalViewport) { useExternalViewport = false; updateClips() }
    }

    /** Replace all chips (keeps already-attached child views and their explicit LayoutParams). */
    fun setChipViews(views: List<View>) {
        removeAllViews()
        for (v in views) {
            (v.parent as? ViewGroup)?.removeView(v)
            addView(v)
        }
        lastClips.keys.retainAll(views.toSet())
        requestLayout()
        updateClips()
    }

    fun naturalRowWidth(): Int {
        if (childCount == 0) return 0
        var total = 0
        for (i in 0 until childCount) total += maxOf(0, getChildAt(i).layoutParams?.width ?: 0)
        total += gap * (childCount - 1).coerceAtLeast(0)
        return total
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val wSize = MeasureSpec.getSize(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val dfltH = StripGeometry.px(StripGeometry.STRIP_HEIGHT_DP.toFloat(), d)
        var maxChildH = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val lp = child.layoutParams
            val cw = lp?.width?.takeIf { it > 0 } ?: measuredNaturalChildWidth(child)
            val ch = lp?.height?.takeIf { it > 0 } ?: StripGeometry.px(StripGeometry.CHIP_HEIGHT_DP.toFloat(), d)
            child.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
            if (ch > maxChildH) maxChildH = ch
        }
        // HorizontalScrollView measures children UNSPECIFIED unless fillViewport is on.
        // Use the row's explicit planned pixel width (still allowing wrap-content callers
        // with no positive width).
        val plannedW = layoutParams?.width?.takeIf { it > 0 }
        val measuredW = when {
            wMode == MeasureSpec.EXACTLY -> wSize
            plannedW != null -> plannedW
            else -> naturalRowWidth()
        }
        val measuredH = when (hMode) {
            MeasureSpec.EXACTLY -> hSize
            MeasureSpec.AT_MOST -> minOf(hSize, maxOf(dfltH, maxChildH))
            else -> maxOf(dfltH, maxChildH)
        }
        setMeasuredDimension(measuredW, measuredH)
    }

    private fun measuredNaturalChildWidth(v: View): Int {
        v.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return v.measuredWidth
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val n = childCount
        if (n == 0) { updateClips(); return }
        var total = 0
        val widths = IntArray(n)
        for (i in 0 until n) {
            val child = getChildAt(i)
            val cw = child.measuredWidth.takeIf { it > 0 } ?: child.layoutParams?.width ?: 0
            widths[i] = cw
            total += cw
        }
        total += gap * (n - 1).coerceAtLeast(0)
        var start = 0
        if (centerSingle && total < w) start = (w - total) / 2
        var x = if (rtl) w - start else start
        for (i in 0 until n) {
            val child = getChildAt(i)
            val cw = widths[i]
            val ch = child.measuredHeight.takeIf { it > 0 } ?: child.layoutParams?.height ?: h
            val top = ((h - ch) / 2).coerceAtLeast(0)
            val left = if (rtl) x - cw else x
            child.layout(left, top, left + cw, top + ch)
            if (rtl) x -= cw + gap else x += cw + gap
        }
        updateClips()
    }

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        lastClips.remove(child)
    }

    override fun onViewRemoved(child: View) {
        super.onViewRemoved(child)
        lastClips.remove(child)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (scrollListener == null) {
            val l = ViewTreeObserver.OnScrollChangedListener { updateClips() }
            scrollListener = l
            viewTreeObserver.addOnScrollChangedListener(l)
        }
        post { updateClips() }
    }

    override fun onDetachedFromWindow() {
        activeTouchGesture = false
        scrollListener?.let { l ->
            if (viewTreeObserver.isAlive) viewTreeObserver.removeOnScrollChangedListener(l)
        }
        scrollListener = null
        lastClips.clear()
        super.onDetachedFromWindow()
    }

    private fun computeViewport(out: Rect) {
        if (useExternalViewport) {
            out.set(externalViewport)
            return
        }
        val scroll = parent as? HorizontalScrollView
        if (scroll != null && scroll.width > 0) {
            out.set(scroll.scrollX, 0, scroll.scrollX + scroll.width, height)
        } else if (width > 0 || height > 0) {
            out.set(0, 0, width, height)
        } else {
            out.setEmpty()
        }
    }

    /** Update each child surface's clip bounds only when they changed. */
    fun updateClips() {
        computeViewport(viewport)
        val setter = clipSetter
        val n = childCount
        for (i in 0 until n) {
            val child = getChildAt(i)
            val cl = child.left
            val ct = child.top
            val cr = child.right
            val cb = child.bottom
            val il = maxOf(cl, viewport.left)
            val it = maxOf(ct, viewport.top)
            val ir = minOf(cr, viewport.right)
            val ib = minOf(cb, viewport.bottom)
            val clippedL: Int; val clippedT: Int; val clippedR: Int; val clippedB: Int
            if (ir <= il || ib <= it) {
                clippedL = 0; clippedT = 0; clippedR = 0; clippedB = 0
            } else {
                clippedL = il - cl; clippedT = it - ct; clippedR = ir - cl; clippedB = ib - ct
            }
            val last = lastClips[child]
            if (last == null || last[0] != clippedL || last[1] != clippedT || last[2] != clippedR || last[3] != clippedB) {
                val arr = last ?: IntArray(4).also { lastClips[child] = it }
                arr[0] = clippedL; arr[1] = clippedT; arr[2] = clippedR; arr[3] = clippedB
                if (setter != null) {
                    tmp.set(clippedL, clippedT, clippedR, clippedB)
                    try { setter(child, Rect(tmp)) } catch (_: Exception) {}
                }
            }
        }
    }

    private fun insideViewport(x: Float, y: Float): Boolean =
        !viewport.isEmpty && x >= viewport.left && x <= viewport.right && y >= viewport.top && y <= viewport.bottom

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        computeViewport(viewport)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!insideViewport(ev.x, ev.y)) return false
                val handled = super.dispatchTouchEvent(ev)
                activeTouchGesture = handled
                return handled
            }
            MotionEvent.ACTION_MOVE -> {
                if (!activeTouchGesture) return false
                if (!insideViewport(ev.x, ev.y)) {
                    // Touch left the clipped viewport: cancel the child's gesture so a remote
                    // surface cannot stay pressed, and consume the cancel.
                    val cancel = MotionEvent.obtain(ev)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    try { super.dispatchTouchEvent(cancel) } catch (_: Exception) {}
                    cancel.recycle()
                    activeTouchGesture = false
                    return true
                }
                return super.dispatchTouchEvent(ev)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!activeTouchGesture) return false
                activeTouchGesture = false
                return try { super.dispatchTouchEvent(ev) } catch (_: Exception) { true }
            }
            else -> {
                if (!activeTouchGesture) return false
                return super.dispatchTouchEvent(ev)
            }
        }
    }
}
