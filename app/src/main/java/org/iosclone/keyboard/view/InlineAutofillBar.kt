package org.iosclone.keyboard.view

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Centre strip lane for Android 11+ inline autofill suggestions.
 *
 * Owns the response generation, indexed slots (one completion each), bounded 600 ms
 * batch timeout with partial success, an attached invisible staging row in the current
 * view tree, suspension/held views for modal blockers, z-order control for real key
 * popup overlap, and the single HorizontalScrollView lane plus optional fixed pinned
 * group. It has no API 30 framework types in its signatures, so it is safe to load on
 * older APIs; platform inflate/clip/z-order calls come through lambdas.
 */
class InlineAutofillBar(context: Context) : FrameLayout(context) {

    /** One inline suggestion to inflate; specs are validated by the bar before inflate. */
    data class BarSlot(
        val pinned: Boolean,
        val minWidthPx: Int,
        val maxWidthPx: Int,
        val minHeightPx: Int,
        val maxHeightPx: Int,
        /** Call exactly once; callback may receive null/throw/late. */
        val inflate: (callback: (View?) -> Unit) -> Unit
    )

    data class ChipMetric(val widthPx: Int, val pinned: Boolean)

    data class ChipEntry(val view: View, val widthPx: Int, val heightPx: Int, val pinned: Boolean)

    var onChipsChanged: (() -> Unit)? = null

    var clipSetter: ((View, Rect) -> Unit)? = null
        set(value) { field = value; scrollClip.clipSetter = value; pinnedClip.clipSetter = value }

    var zOrderSetter: ((View, Boolean) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())
    private var density = d
    private var stripHeightPx = StripGeometry.px(StripGeometry.STRIP_HEIGHT_DP.toFloat(), d)
    private var chipHeightPx = StripGeometry.px(StripGeometry.CHIP_HEIGHT_DP.toFloat(), d)
    var maxChipWidthPx = StripGeometry.px(StripGeometry.MAX_CHIP_WIDTH_DP.toFloat(), d)
        private set
    var rtl: Boolean = false
        set(value) { field = value; scrollClip.setRtl(value); pinnedClip.setRtl(value) }

    private val stagingRow = FrameLayout(context).apply {
        visibility = INVISIBLE
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    private val scrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isFillViewport = false
        clipChildren = true
        visibility = GONE
    }
    private val scrollClip = InlineContentClipView(context)
    private val pinnedClip = InlineContentClipView(context).apply { visibility = GONE }

    private var generation = 0L
    private var responsePending = false
    private var slots: List<SlotState> = emptyList()
    private var committedChips: List<ChipEntry> = emptyList()
    private var heldViews: List<ChipEntry> = emptyList()
    private var heldGeneration = -1L
    private var suspended = false
    private var surfacesOnTop = true
    private var timeoutRunnable: Runnable? = null
    private var plan: StripLayoutResult? = null
    private var assignedScroll: List<View> = emptyList()
    private var assignedPinned: List<View> = emptyList()
    private var resetScrollPending = false

    private class SlotState(
        val index: Int,
        val spec: BarSlot,
        val validSpec: Boolean,
        var completed: Boolean = false,
        var failed: Boolean = false,
        var view: View? = null,
        var widthPx: Int = 0,
        var heightPx: Int = 0
    )

    init {
        clipChildren = true
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(stagingRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, stripHeightPx))
        scrollView.addView(scrollClip, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, stripHeightPx
        ))
        addView(scrollView, FrameLayout.LayoutParams(0, stripHeightPx))
        addView(pinnedClip, FrameLayout.LayoutParams(0, stripHeightPx))
        scrollView.setOnScrollChangeListener { _, _, _, _, _ -> scrollClip.updateClips() }
        scrollView.post { applyRtlScrollReset() }
        scrollClip.clipSetter = { v, r -> clipSetter?.invoke(v, r) }
        pinnedClip.clipSetter = { v, r -> clipSetter?.invoke(v, r) }
    }

    fun configure(stripHeightPx: Int, chipHeightPx: Int, maxChipWidthPx: Int, density: Float) {
        this.density = density
        this.stripHeightPx = stripHeightPx
        this.chipHeightPx = chipHeightPx
        this.maxChipWidthPx = maxChipWidthPx.coerceAtLeast(1)
        val sLp = stagingRow.layoutParams
        if (sLp != null && (sLp.width != LayoutParams.MATCH_PARENT || sLp.height != stripHeightPx)) {
            sLp.height = stripHeightPx; stagingRow.layoutParams = sLp
        }
        for (tv in listOf(scrollView, pinnedClip)) {
            val lp = tv.layoutParams
            if (lp != null && lp.height != stripHeightPx) { lp.height = stripHeightPx; tv.layoutParams = lp }
        }
        if (scrollClip.layoutParams?.height != stripHeightPx) {
            scrollClip.layoutParams?.height = stripHeightPx
        }
        requestLayout()
    }

    val reserveProviderPx: Int
        get() = min(StripGeometry.px(StripGeometry.MIN_PROVIDER_VIEWPORT_DP.toFloat(), density), maxChipWidthPx)

    fun generationForTest(): Long = generation
    fun isPendingForTest(): Boolean = responsePending
    fun hasCommittedForTest(): Boolean = committedChips.isNotEmpty()
    fun isSuspendedForTest(): Boolean = suspended
    fun surfacesOnTopForTest(): Boolean = surfacesOnTop
    fun stagedCountForTest(): Int = stagingRow.childCount
    fun displayedViewsForTest(): List<View> = committedChips.map { it.view }
    fun chipMetrics(): List<ChipMetric> = if (suspended) emptyList() else committedChips.map { ChipMetric(it.widthPx, it.pinned) }

    /** True when this bar has committed chips or an in-flight response (strip lane ownership). */
    val ownsStrip: Boolean get() = responsePending || committedChips.isNotEmpty()

    /** Determine whether a point in bar coordinates is inside displayed inline content. */
    fun containsInlinePoint(x: Float, y: Float): Boolean {
        if (committedChips.isEmpty() || suspended) return false
        fun inside(v: View): Boolean {
            if (v.visibility != View.VISIBLE) return false
            val loc = IntArray(2)
            v.getLocationInWindow(loc)
            val mine = IntArray(2)
            getLocationInWindow(mine)
            val l = loc[0] - mine[0]
            val t = loc[1] - mine[1]
            return x >= l && x <= l + v.width && y >= t && y <= t + v.height
        }
        return committedChips.any { inside(it.view) }
    }

    fun submitResponse(input: List<BarSlot>) {
        // Retire every old displayed/held/staged surface immediately.
        val gen = ++generation
        cancelTimeout()
        retireEverything()
        responsePending = false
        if (input.isEmpty()) {
            onChipsChanged?.invoke()
            return
        }
        val capped = input.take(StripGeometry.RENDERED_SUGGESTION_CAP)
        responsePending = true
        val list = ArrayList<SlotState>(capped.size)
        for ((index, slot) in capped.withIndex()) {
            val valid = isSpecValid(slot)
            list += SlotState(index, slot, valid)
        }
        slots = list
        var calledAny = false
        for (s in list) {
            if (!s.validSpec) {
                s.completed = true
                s.failed = true
                continue
            }
            calledAny = true
            var callbackUsed = false
            try {
                s.spec.inflate { view ->
                    if (!callbackUsed) {
                        callbackUsed = true
                        onSlotResult(gen, s.index, view)
                    }
                }
            } catch (_: Throwable) {
                if (!callbackUsed) {
                    callbackUsed = true
                    onSlotResult(gen, s.index, null)
                }
            }
        }
        if (!calledAny || list.all { it.completed }) {
            commitGeneration(gen)
        } else {
            val r = Runnable { commitGeneration(gen) }
            timeoutRunnable = r
            handler.postDelayed(r, StripGeometry.RESPONSE_TIMEOUT_MS)
        }
        onChipsChanged?.invoke()
    }

    private fun isSpecValid(slot: BarSlot): Boolean {
        if (slot.minWidthPx <= 0 || slot.maxWidthPx <= 0 || slot.minHeightPx <= 0 || slot.maxHeightPx <= 0) return false
        if (slot.minWidthPx > slot.maxWidthPx || slot.minHeightPx > slot.maxHeightPx) return false
        if (slot.minWidthPx > maxChipWidthPx || slot.maxWidthPx > maxChipWidthPx) return false
        if (chipHeightPx < slot.minHeightPx || chipHeightPx > slot.maxHeightPx) return false
        return true
    }

    private fun onSlotResult(gen: Long, index: Int, view: View?) {
        if (gen != generation || !responsePending) return
        val slot = slots.firstOrNull { it.index == index } ?: return
        if (slot.completed) return // only the first completion counts
        slot.completed = true
        if (view == null) {
            slot.failed = true
        } else {
            val lp = view.layoutParams
            val w = lp?.width ?: -1
            val h = lp?.height ?: -1
            if (w <= 0 || h <= 0 || w > maxChipWidthPx || h > chipHeightPx) {
                slot.failed = true
            } else {
                // Explicit positive pixel LayoutParams; never fall back to WRAP_CONTENT.
                view.layoutParams = ViewGroup.LayoutParams(w, h)
                view.visibility = View.INVISIBLE
                (view.parent as? ViewGroup)?.removeView(view)
                try {
                    stagingRow.addView(view)
                } catch (_: Throwable) {
                    slot.failed = true
                }
                if (!slot.failed) {
                    slot.view = view
                    slot.widthPx = w
                    slot.heightPx = h
                }
            }
        }
        if (slots.all { it.completed }) commitGeneration(gen)
    }

    private fun commitGeneration(gen: Long) {
        if (gen != generation || !responsePending) return
        responsePending = false
        cancelTimeout()
        val ready = ArrayList<ChipEntry>()
        for (s in slots) {
            if (!s.completed) { s.completed = true; s.failed = true }
            val v = s.view ?: continue
            if (s.failed) continue
            (v.parent as? ViewGroup)?.removeView(v)
            v.visibility = View.VISIBLE
            ready += ChipEntry(v, s.widthPx, s.heightPx, s.spec.pinned)
        }
        slots = emptyList()
        if (ready.isEmpty()) {
            retireEverything()
            onChipsChanged?.invoke()
            return
        }
        committedChips = ready
        if (suspended) {
            heldViews = ready
            heldGeneration = gen
            for (e in ready) e.view.visibility = View.INVISIBLE
            clearDisplayedContainers()
        } else {
            heldViews = emptyList()
            heldGeneration = -1L
        }
        resetScrollPending = true
        onChipsChanged?.invoke()
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let { handler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    /** Remove every staged/displayed/held child and drop all references. */
    private fun retireEverything() {
        stagingRow.removeAllViews()
        clearDisplayedContainers()
        committedChips = emptyList()
        heldViews = emptyList()
        heldGeneration = -1L
        slots = emptyList()
        responsePending = false
        timeoutRunnable = null
        assignedScroll = emptyList()
        assignedPinned = emptyList()
        resetScrollPending = false
        scrollView.visibility = GONE
        pinnedClip.visibility = GONE
    }

    private fun clearDisplayedContainers() {
        for (v in assignedScroll + assignedPinned + committedChips.map { it.view }) {
            try { (v.parent as? ViewGroup)?.removeView(v) } catch (_: Throwable) {}
        }
        scrollClip.setChipViews(emptyList())
        pinnedClip.setChipViews(emptyList())
        assignedScroll = emptyList()
        assignedPinned = emptyList()
    }

    /** Cancels everything (finish/hide/replacement/destroy/touch exploration retire). */
    fun clearAll() {
        generation++
        cancelTimeout()
        retireEverything()
        plan = null
        onChipsChanged?.invoke()
    }

    /** Suspend/resume active surfaces for a modal/transient blocker; keeps latest generation. */
    fun setSuspended(value: Boolean) {
        if (suspended == value) return
        suspended = value
        if (value) {
            // Detach committed views into held list (still tagged by current generation).
            if (committedChips.isNotEmpty()) {
                heldViews = committedChips
                heldGeneration = generation
                for (e in committedChips) e.view.visibility = View.INVISIBLE
            }
            clearDisplayedContainers()
            scrollView.visibility = GONE
            pinnedClip.visibility = GONE
        } else {
            if (heldGeneration == generation && committedChips.isNotEmpty()) {
                heldViews = emptyList()
                heldGeneration = -1L
                for (e in committedChips) e.view.visibility = View.VISIBLE
            }
            onChipsChanged?.invoke()
        }
    }

    fun setSurfacesOnTop(onTop: Boolean) {
        if (surfacesOnTop == onTop) return
        surfacesOnTop = onTop
        applyZOrderToDisplayed()
    }

    private fun applyZOrderToDisplayed() {
        val setter = zOrderSetter ?: return
        if (suspended) return
        for (e in committedChips) {
            if (e.view.parent != null) try { setter(e.view, surfacesOnTop) } catch (_: Throwable) {}
        }
    }

    /** Called by the service after layout planning (positions in bar pixels). */
    fun applyPlan(result: StripLayoutResult) {
        plan = result
        val showInline = result.inlineActive && committedChips.isNotEmpty() && !suspended
        if (!showInline) {
            if (assignedScroll.isNotEmpty() || assignedPinned.isNotEmpty()) clearDisplayedContainers()
            else if (suspended) clearDisplayedContainers()
            scrollView.visibility = GONE
            pinnedClip.visibility = GONE
            return
        }
        val scrollViews = result.scrollIndices.mapNotNull { committedChips.getOrNull(it)?.view }
        val pinnedViews = result.pinnedIndices.mapNotNull { committedChips.getOrNull(it)?.view }
        if (scrollViews != assignedScroll) {
            assignedScroll = scrollViews
            for (v in scrollViews) v.visibility = View.VISIBLE
            scrollClip.setChipViews(scrollViews)
        }
        if (pinnedViews != assignedPinned) {
            assignedPinned = pinnedViews
            for (v in pinnedViews) v.visibility = View.VISIBLE
            pinnedClip.setChipViews(pinnedViews)
        }
        // All owned views not in either group must not stay attached elsewhere.
        val assignedSet = (scrollViews + pinnedViews).toSet()
        for (e in committedChips) if (e.view !in assignedSet) {
            try { (e.view.parent as? ViewGroup)?.removeView(e.view) } catch (_: Throwable) {}
            e.view.visibility = View.INVISIBLE
        }

        // Position scroll lane.
        val laneLeft = result.scrollLaneLeftPx
        val laneWidth = max(0, result.scrollLaneRightPx - laneLeft)
        if (scrollViews.isNotEmpty() && laneWidth > 0) {
            scrollView.visibility = View.VISIBLE
            val lp = scrollView.layoutParams as LayoutParams
            lp.gravity = Gravity.TOP or Gravity.LEFT
            if (lp.leftMargin != laneLeft || lp.width != laneWidth || lp.height != stripHeightPx) {
                lp.leftMargin = laneLeft; lp.width = laneWidth; lp.height = stripHeightPx
                scrollView.layoutParams = lp
            }
            scrollClip.setRtl(result.rtlForLayout())
            scrollClip.setCenterSingle(result.centerSingle && scrollViews.size == 1)
            val slp = scrollClip.layoutParams
            val contentW = max(1, result.scrollContentViewWidthPx)
            if (slp.width != contentW || slp.height != stripHeightPx) {
                slp.width = contentW; slp.height = stripHeightPx
                scrollClip.layoutParams = slp
            }
            scrollClip.clearExternalViewport()
            scrollClip.updateClips()
        } else {
            scrollView.visibility = GONE
        }

        // Position optional fixed pinned group.
        if (pinnedViews.isNotEmpty() && result.pinnedWidthPx > 0) {
            pinnedClip.visibility = View.VISIBLE
            val lp = pinnedClip.layoutParams as LayoutParams
            lp.gravity = Gravity.TOP or Gravity.LEFT
            if (lp.leftMargin != result.pinnedLeftPx || lp.width != result.pinnedWidthPx || lp.height != stripHeightPx) {
                lp.leftMargin = result.pinnedLeftPx; lp.width = result.pinnedWidthPx; lp.height = stripHeightPx
                pinnedClip.layoutParams = lp
            }
            pinnedClip.setRtl(result.rtlForLayout())
            pinnedClip.setCenterSingle(false)
            pinnedClip.setExternalViewport(0, 0, result.pinnedWidthPx, stripHeightPx)
            pinnedClip.updateClips()
        } else {
            pinnedClip.visibility = GONE
            pinnedClip.clearExternalViewport()
        }
        applyZOrderToDisplayed()
        if (resetScrollPending) {
            resetScrollPending = false
            scrollView.post { applyRtlScrollReset() }
        }
    }

    private fun StripLayoutResult.rtlForLayout(): Boolean = rtl

    private fun applyRtlScrollReset() {
        val maxScroll = max(0, scrollClip.width - scrollView.width)
        if (rtl) scrollView.scrollTo(maxScroll, 0) else scrollView.scrollTo(0, 0)
        scrollClip.updateClips()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        scrollClip.updateClips()
        pinnedClip.updateClips()
        if (resetScrollPending) {
            resetScrollPending = false
            applyRtlScrollReset()
        }
    }

    override fun onDetachedFromWindow() {
        scrollClip.updateClips()
        super.onDetachedFromWindow()
    }
}
